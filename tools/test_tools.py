#!/usr/bin/env python3
"""Tests for tools/khata_pc_server.py and tools/khata_decrypt.py.

Run with: python3 tools/test_tools.py
"""

import base64
import gzip
import hashlib
import http.client
import io
import os
import shutil
import sys
import tempfile
import threading
import time
import unittest
import xml.etree.ElementTree as ET
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import khata_decrypt  # noqa: E402
import khata_pc_server  # noqa: E402

try:
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    HAVE_CRYPTO = True
except ImportError:
    AESGCM = None
    HAVE_CRYPTO = False

PASSWORD = "correct-horse-battery"
USER = "khata"
MAX_BODY = 512 * 1024 * 1024
DAV = "{DAV:}"


class ServerTestCase(unittest.TestCase):
    def setUp(self):
        self.base = tempfile.mkdtemp(prefix="khata-test-")
        self.data = os.path.join(self.base, "data")
        self.secret = os.path.join(self.base, "secret.txt")
        with open(self.secret, "w") as f:
            f.write("do not serve")
        # Keep the request log out of the test output; the tests inspect it.
        self.log = io.StringIO()
        patcher = mock.patch("sys.stderr", self.log)
        patcher.start()
        self.addCleanup(patcher.stop)

        self.server = khata_pc_server.make_server(self.data, USER, PASSWORD, "127.0.0.1", 0)
        self.port = self.server.server_address[1]
        thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(self._stop_server, thread)
        self.addCleanup(shutil.rmtree, self.base, True)
        self.auth = "Basic " + base64.b64encode(f"{USER}:{PASSWORD}".encode()).decode()

    def _stop_server(self, thread):
        self.server.shutdown()
        self.server.server_close()
        thread.join(5)

    def request(self, method, path, body=None, headers=None, auth=True):
        h = dict(headers or {})
        if auth:
            h.setdefault("Authorization", self.auth)
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        try:
            conn.request(method, path, body=body, headers=h)
            resp = conn.getresponse()
            data = resp.read()
            return resp.status, resp.getheaders(), data
        finally:
            conn.close()

    def put(self, name, data):
        return self.request("PUT", "/khata/" + name, body=data)

    def listing(self, depth="1"):
        status, _, body = self.request("PROPFIND", "/khata/", headers={"Depth": depth})
        self.assertEqual(status, 207)
        root = ET.fromstring(body)
        hrefs = {}
        for resp in root.findall(DAV + "response"):
            href = resp.find(DAV + "href").text
            prop = resp.find(DAV + "propstat/" + DAV + "prop")
            is_coll = prop.find(DAV + "resourcetype/" + DAV + "collection") is not None
            length = prop.find(DAV + "getcontentlength")
            hrefs[href] = (is_coll, None if length is None else int(length.text))
        return hrefs

    def tree_snapshot(self):
        out = set()
        for dirpath, dirnames, filenames in os.walk(self.base):
            for n in dirnames + filenames:
                out.add(os.path.relpath(os.path.join(dirpath, n), self.base))
        return out


class AuthTests(ServerTestCase):
    def test_401_without_credentials(self):
        status, headers, _ = self.request("OPTIONS", "/khata/", auth=False)
        self.assertEqual(status, 401)
        self.assertIn(('WWW-Authenticate', 'Basic realm="khata"'), headers)

    def test_401_with_wrong_password(self):
        bad = "Basic " + base64.b64encode(f"{USER}:wrong-password".encode()).decode()
        status, _, _ = self.request("PROPFIND", "/khata/", headers={"Authorization": bad})
        self.assertEqual(status, 401)

    def test_401_with_wrong_user(self):
        bad = "Basic " + base64.b64encode(f"mallory:{PASSWORD}".encode()).decode()
        status, _, _ = self.request("GET", "/khata/x.khata", headers={"Authorization": bad})
        self.assertEqual(status, 401)

    def test_401_with_malformed_header(self):
        status, _, _ = self.request("GET", "/khata/x", headers={"Authorization": "Basic !!!not-base64"})
        self.assertEqual(status, 401)

    def test_authorization_never_logged(self):
        self.request("PROPFIND", "/khata/", headers={"Depth": "0"})
        logged = self.log.getvalue()
        self.assertIn("PROPFIND", logged)
        self.assertNotIn("Authorization", logged)
        self.assertNotIn(base64.b64encode(f"{USER}:{PASSWORD}".encode()).decode(), logged)
        self.assertNotIn(PASSWORD, logged)


class PasswordStartupTests(unittest.TestCase):
    def test_refuses_without_password(self):
        with mock.patch.dict(os.environ, {}, clear=True), mock.patch("sys.stderr", io.StringIO()):
            self.assertEqual(khata_pc_server.main(["--dir", tempfile.gettempdir()]), 2)

    def test_refuses_short_password(self):
        with mock.patch.dict(os.environ, {"KHATA_PASSWORD": "short"}, clear=True), \
                mock.patch("sys.stderr", io.StringIO()):
            self.assertEqual(khata_pc_server.main(["--dir", tempfile.gettempdir()]), 2)


class ProtocolTests(ServerTestCase):
    def test_propfind_empty_folder(self):
        entries = self.listing("1")
        self.assertEqual(entries, {"/khata/": (True, None)})

    def test_propfind_depth_0_has_no_children(self):
        self.put("a.khata", b"x")
        self.assertEqual(list(self.listing("0")), ["/khata/"])

    def test_propfind_lists_files_with_length_and_escaped_hrefs(self):
        self.put("a%20b%26c.khata", b"12345")
        entries = self.listing("1")
        self.assertEqual(entries["/khata/a%20b%26c.khata"], (False, 5))

    def test_propfind_depth_infinity_refused(self):
        status, _, _ = self.request("PROPFIND", "/khata/", headers={"Depth": "infinity"})
        self.assertEqual(status, 403)

    def test_put_move_propfind_get_delete_cycle(self):
        payload = os.urandom(4096)
        self.assertEqual(self.put("x.khata.part", payload)[0], 201)
        status, _, _ = self.request("MOVE", "/khata/x.khata.part", headers={
            "Destination": f"http://127.0.0.1:{self.port}/khata/x.khata",
            "Overwrite": "T",
        })
        self.assertEqual(status, 201)

        self.assertEqual(list(self.listing("1")), ["/khata/", "/khata/x.khata"])
        status, _, body = self.request("GET", "/khata/x.khata")
        self.assertEqual(status, 200)
        self.assertEqual(body, payload)

        self.assertEqual(self.request("DELETE", "/khata/x.khata")[0], 204)
        self.assertEqual(self.request("DELETE", "/khata/x.khata")[0], 404)
        self.assertEqual(self.request("GET", "/khata/x.khata")[0], 404)

    def test_put_replaces_existing_with_204(self):
        self.put("y.khata", b"one")
        self.assertEqual(self.put("y.khata", b"two")[0], 204)
        self.assertEqual(self.request("GET", "/khata/y.khata")[2], b"two")

    def test_head_has_length_and_no_body(self):
        self.put("h.khata", b"abcdef")
        status, headers, body = self.request("HEAD", "/khata/h.khata")
        self.assertEqual(status, 200)
        self.assertIn(("Content-Length", "6"), headers)
        self.assertEqual(body, b"")

    def test_move_overwrite_false_refused_when_target_exists(self):
        self.put("m.khata.part", b"new")
        self.put("m.khata", b"old")
        status, _, _ = self.request("MOVE", "/khata/m.khata.part", headers={
            "Destination": "/khata/m.khata", "Overwrite": "F"})
        self.assertEqual(status, 412)
        self.assertEqual(self.request("GET", "/khata/m.khata")[2], b"old")
        status, _, _ = self.request("MOVE", "/khata/m.khata.part", headers={
            "Destination": "/khata/m.khata", "Overwrite": "T"})
        self.assertEqual(status, 204)
        self.assertEqual(self.request("GET", "/khata/m.khata")[2], b"new")

    def test_move_missing_source_is_404(self):
        status, _, _ = self.request("MOVE", "/khata/none.part", headers={"Destination": "/khata/n.khata"})
        self.assertEqual(status, 404)

    def test_put_without_content_length_is_411(self):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        try:
            conn.putrequest("PUT", "/khata/y.khata.part", skip_accept_encoding=True)
            conn.putheader("Authorization", self.auth)
            conn.endheaders()
            self.assertEqual(conn.getresponse().status, 411)
        finally:
            conn.close()
        self.assertEqual(self.listing("1"), {"/khata/": (True, None)})

    def test_put_over_limit_is_413(self):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        try:
            conn.putrequest("PUT", "/khata/big.khata", skip_accept_encoding=True)
            conn.putheader("Authorization", self.auth)
            conn.putheader("Content-Length", str(MAX_BODY + 1))
            conn.endheaders()
            self.assertEqual(conn.getresponse().status, 413)
        finally:
            conn.close()
        self.assertFalse(os.path.exists(os.path.join(self.data, "big.khata")))

    def test_mkcol_refused(self):
        self.assertEqual(self.request("MKCOL", "/khata/")[0], 405)
        self.assertEqual(self.request("MKCOL", "/khata/newdir/")[0], 403)
        self.assertEqual(self.request("MKCOL", "/elsewhere/")[0], 403)

    def test_hidden_names_refused(self):
        self.assertEqual(self.put(".hidden", b"x")[0], 400)
        self.assertFalse(os.path.exists(os.path.join(self.data, ".hidden")))

    def test_symlink_out_of_folder_is_not_served_or_listed(self):
        os.symlink(self.secret, os.path.join(self.data, "link.khata"))
        self.assertEqual(self.request("GET", "/khata/link.khata")[0], 404)
        self.assertEqual(self.request("DELETE", "/khata/link.khata")[0], 404)
        self.assertNotIn("/khata/link.khata", self.listing("1"))
        self.assertTrue(os.path.exists(self.secret))


class TraversalTests(ServerTestCase):
    def test_traversal_attempts_are_rejected_and_write_nothing(self):
        before = self.tree_snapshot()
        bad_paths = [
            "/khata/..%2F..%2Fetc%2Fpasswd",
            "/khata/%2e%2e",
            "/khata/%2E%2E%2Fsecret.txt",
            "/khata/..%5C..%5Cescape.khata",
            "/khata/%00nul",
        ]
        for path in bad_paths:
            with self.subTest(path=path):
                status, _, _ = self.request("PUT", path, body=b"pwned")
                self.assertEqual(status, 400)
                status, _, _ = self.request("GET", path)
                self.assertEqual(status, 400)
        self.assertEqual(self.request("PUT", "/other/x", body=b"pwned")[0], 404)
        self.assertEqual(self.request("GET", "/other/x")[0], 404)
        self.assertEqual(self.request("PUT", "/khata/a/b", body=b"pwned")[0], 400)
        self.assertEqual(self.request("PROPFIND", "/khata/%2e%2e", headers={"Depth": "0"})[0], 400)

        status, _, _ = self.request("MOVE", "/khata/..%2F..%2Fx", headers={"Destination": "/khata/y.khata"})
        self.assertEqual(status, 400)
        status, _, _ = self.request("MOVE", "/khata/secret.txt", headers={"Destination": "/khata/..%2Fx"})
        self.assertEqual(status, 400)

        self.assertEqual(self.tree_snapshot(), before)
        with open(self.secret) as f:
            self.assertEqual(f.read(), "do not serve")


@unittest.skipUnless(HAVE_CRYPTO, "cryptography is not installed")
class DecryptRoundTripTests(unittest.TestCase):
    PAYLOAD = b'{"schemaVersion": 1, "accounts": [{"name": "Cash"}]}'

    @staticmethod
    def build_blob(payload, passphrase, iterations=100_000):
        salt = os.urandom(16)
        nonce = os.urandom(12)
        header = b"KHATA1\n" + bytes([1]) + iterations.to_bytes(4, "big") + salt + nonce
        key = hashlib.pbkdf2_hmac("sha256", passphrase.encode("utf-8"), salt, iterations, 32)
        ciphertext = AESGCM(key).encrypt(nonce, gzip.compress(payload), header)
        return header + ciphertext

    def test_round_trip(self):
        blob = self.build_blob(self.PAYLOAD, "pässphrase")
        self.assertEqual(khata_decrypt.decrypt_backup(blob, "pässphrase"), self.PAYLOAD)

    def test_wrong_passphrase_fails(self):
        blob = self.build_blob(self.PAYLOAD, "right")
        with self.assertRaises(khata_decrypt.WrongPassphraseError):
            khata_decrypt.decrypt_backup(blob, "wrong")

    def test_tampered_header_fails_authentication(self):
        blob = bytearray(self.build_blob(self.PAYLOAD, "right"))
        blob[20] ^= 0x01  # inside the salt: changes the key, and the AAD
        with self.assertRaises(khata_decrypt.WrongPassphraseError):
            khata_decrypt.decrypt_backup(bytes(blob), "right")


class DecryptFormatTests(unittest.TestCase):
    def test_not_a_khata_backup(self):
        with self.assertRaises(khata_decrypt.BackupFormatError):
            khata_decrypt.decrypt_backup(b"PK\x03\x04" + b"\0" * 100, "pw")

    def test_too_short(self):
        with self.assertRaises(khata_decrypt.BackupFormatError):
            khata_decrypt.decrypt_backup(b"KHATA1\n\x01", "pw")

    def test_bad_version(self):
        blob = b"KHATA1\n" + bytes([2]) + (600_000).to_bytes(4, "big") + b"\0" * 40
        with self.assertRaises(khata_decrypt.BackupFormatError):
            khata_decrypt.decrypt_backup(blob, "pw")

    def test_iterations_out_of_range(self):
        for iterations in (99_999, 10_000_001):
            with self.subTest(iterations=iterations):
                blob = b"KHATA1\n" + bytes([1]) + iterations.to_bytes(4, "big") + b"\0" * 40
                with self.assertRaises(khata_decrypt.BackupFormatError):
                    khata_decrypt.decrypt_backup(blob, "pw")


class HardeningTests(ServerTestCase):
    def test_busy_server_answers_503(self):
        slots = self.server.khata_slots
        taken = 0
        while slots.acquire(blocking=False):
            taken += 1
        try:
            self.assertEqual(self.request("OPTIONS", "/khata/")[0], 503)
        finally:
            for _ in range(taken):
                slots.release()
        self.assertEqual(self.request("OPTIONS", "/khata/")[0], 200)

    def test_request_past_deadline_gets_408_and_leaves_no_file(self):
        with mock.patch.object(khata_pc_server, "REQUEST_DEADLINE", 0):
            conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
            try:
                conn.request("PUT", "/khata/slow.khata", body=b"x" * (3 * khata_pc_server.CHUNK),
                             headers={"Authorization": self.auth})
                self.assertEqual(conn.getresponse().status, 408)
            finally:
                conn.close()
        self.assertEqual(self.listing("1"), {"/khata/": (True, None)})

    def test_repeated_failures_block_ip_with_429(self):
        bad = "Basic " + base64.b64encode(f"{USER}:nope-nope".encode()).decode()
        for _ in range(khata_pc_server.AUTH_FAIL_LIMIT):
            self.assertEqual(self.request("OPTIONS", "/khata/", headers={"Authorization": bad}, auth=False)[0], 401)
        # Correct credentials are refused too while the block lasts.
        status, headers, _ = self.request("PROPFIND", "/khata/", headers={"Depth": "0"})
        self.assertEqual(status, 429)
        self.assertIn(("Retry-After", "300"), headers)

    def test_block_lifts_when_window_passes(self):
        bad = "Basic " + base64.b64encode(f"{USER}:nope-nope".encode()).decode()
        with mock.patch.object(khata_pc_server, "AUTH_FAIL_WINDOW", 0.5):
            for _ in range(khata_pc_server.AUTH_FAIL_LIMIT):
                self.request("OPTIONS", "/khata/", headers={"Authorization": bad}, auth=False)
            self.assertEqual(self.request("PROPFIND", "/khata/", headers={"Depth": "0"})[0], 429)
            time.sleep(0.6)
            self.assertEqual(self.request("PROPFIND", "/khata/", headers={"Depth": "0"})[0], 207)

    def test_successful_login_clears_failure_count(self):
        bad = "Basic " + base64.b64encode(f"{USER}:nope-nope".encode()).decode()
        for _ in range(khata_pc_server.AUTH_FAIL_LIMIT - 1):
            self.request("OPTIONS", "/khata/", headers={"Authorization": bad}, auth=False)
        self.assertEqual(self.request("PROPFIND", "/khata/", headers={"Depth": "0"})[0], 207)
        for _ in range(khata_pc_server.AUTH_FAIL_LIMIT - 1):
            self.assertEqual(self.request("OPTIONS", "/khata/", headers={"Authorization": bad}, auth=False)[0], 401)

    def test_auth_scheme_is_case_insensitive(self):
        token = base64.b64encode(f"{USER}:{PASSWORD}".encode()).decode()
        for scheme in ("basic", "BASIC", "Basic"):
            with self.subTest(scheme=scheme):
                status, _, _ = self.request("PROPFIND", "/khata/", headers={
                    "Depth": "0", "Authorization": f"{scheme} {token}"}, auth=False)
                self.assertEqual(status, 207)

    def test_content_length_must_be_plain_digits(self):
        for value in ("1_0", "+5", "0x10", "-1", "5 5"):
            with self.subTest(value=value):
                conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
                try:
                    conn.putrequest("PUT", "/khata/cl.khata", skip_accept_encoding=True)
                    conn.putheader("Authorization", self.auth)
                    conn.putheader("Content-Length", value)
                    conn.endheaders()
                    self.assertEqual(conn.getresponse().status, 400)
                finally:
                    conn.close()
        self.assertFalse(os.path.exists(os.path.join(self.data, "cl.khata")))

    def test_get_of_file_gone_after_lookup_is_clean_404(self):
        self.put("gone.khata", b"data")
        ghost = os.path.join(self.data, "ghost.khata")  # stands for a file deleted after the lookup
        with mock.patch.object(khata_pc_server.KhataHandler, "_existing_file", return_value=ghost):
            status, _, body = self.request("GET", "/khata/gone.khata")
        self.assertEqual(status, 404)
        self.assertEqual(body, b"")

    def test_propfind_skips_names_that_are_not_utf8(self):
        self.put("ok.khata", b"1")
        with open(os.path.join(self.data, "bad\udcffname.khata"), "wb") as f:
            f.write(b"2")
        entries = self.listing("1")
        self.assertEqual(list(entries), ["/khata/", "/khata/ok.khata"])


class AuthThrottleTests(unittest.TestCase):
    def test_limit_and_window(self):
        throttle = khata_pc_server.AuthThrottle()
        with mock.patch.object(khata_pc_server, "AUTH_FAIL_LIMIT", 3), \
                mock.patch.object(khata_pc_server, "AUTH_FAIL_WINDOW", 10):
            for now in (0, 1, 2):
                throttle.record_failure("a", now)
            self.assertTrue(throttle.is_blocked("a", 3))
            self.assertFalse(throttle.is_blocked("b", 3))
            self.assertFalse(throttle.is_blocked("a", 12))  # the failure at t=0 has aged out

    def test_success_clears(self):
        throttle = khata_pc_server.AuthThrottle()
        with mock.patch.object(khata_pc_server, "AUTH_FAIL_LIMIT", 2):
            throttle.record_failure("a", 0)
            throttle.record_failure("a", 1)
            self.assertTrue(throttle.is_blocked("a", 2))
            throttle.clear("a")
            self.assertFalse(throttle.is_blocked("a", 2))

    def test_size_is_capped_and_oldest_evicted(self):
        throttle = khata_pc_server.AuthThrottle()
        with mock.patch.object(khata_pc_server, "AUTH_MAX_TRACKED", 2), \
                mock.patch.object(khata_pc_server, "AUTH_FAIL_WINDOW", 100):
            throttle.record_failure("a", 0)
            throttle.record_failure("b", 1)
            throttle.record_failure("c", 2)
            self.assertEqual(set(throttle._failures), {"b", "c"})

    def test_expired_entries_are_pruned_before_eviction(self):
        throttle = khata_pc_server.AuthThrottle()
        with mock.patch.object(khata_pc_server, "AUTH_MAX_TRACKED", 2), \
                mock.patch.object(khata_pc_server, "AUTH_FAIL_WINDOW", 10):
            throttle.record_failure("a", 0)
            throttle.record_failure("b", 1)
            throttle.record_failure("c", 20)
            self.assertEqual(set(throttle._failures), {"c"})


class StaleTempStartupTests(unittest.TestCase):
    def test_stale_temp_files_removed_on_start(self):
        base = tempfile.mkdtemp(prefix="khata-test-")
        self.addCleanup(shutil.rmtree, base, True)
        data = os.path.join(base, "data")
        os.makedirs(data)
        outside = os.path.join(base, "outside.txt")
        with open(outside, "w") as f:
            f.write("keep")
        for name in (".put-abcd_123.tmp", ".put-abcdefgh.tmp.bak", ".put-short.tmp", "keep.khata"):
            with open(os.path.join(data, name), "w") as f:
                f.write("x")
        os.mkdir(os.path.join(data, ".put-dirnamez.tmp"))
        os.symlink(outside, os.path.join(data, ".put-zzzzzzzz.tmp"))

        khata_pc_server.make_server(data, USER, PASSWORD, "127.0.0.1", 0).server_close()

        self.assertFalse(os.path.exists(os.path.join(data, ".put-abcd_123.tmp")))
        for name in (".put-abcdefgh.tmp.bak", ".put-short.tmp", "keep.khata", ".put-dirnamez.tmp"):
            self.assertTrue(os.path.exists(os.path.join(data, name)), name)
        self.assertTrue(os.path.islink(os.path.join(data, ".put-zzzzzzzz.tmp")))
        with open(outside) as f:
            self.assertEqual(f.read(), "keep")


class DecryptHardeningTests(unittest.TestCase):
    """Runs without the cryptography package: AES-GCM is replaced by a pass-through."""

    class FakeAESGCM:
        def __init__(self, key):
            pass

        def decrypt(self, nonce, data, aad):
            return data

    def setUp(self):
        patcher = mock.patch.object(khata_decrypt, "AESGCM", self.FakeAESGCM)
        patcher.start()
        self.addCleanup(patcher.stop)

    def test_damaged_deflate_stream_is_a_format_error(self):
        header = b"KHATA1\n" + bytes([1]) + (100_000).to_bytes(4, "big") + bytes(28)
        bad_gzip = b"\x1f\x8b\x08\x00\x00\x00\x00\x00\x00\xff" + b"\xff" * 20  # invalid deflate block
        with self.assertRaises(khata_decrypt.BackupFormatError) as ctx:
            khata_decrypt.decrypt_backup(header + bad_gzip, "pw")
        self.assertIn("damaged", str(ctx.exception))

    def test_unencodable_passphrase_is_reported(self):
        base = tempfile.mkdtemp(prefix="khata-test-")
        self.addCleanup(shutil.rmtree, base, True)
        path = os.path.join(base, "x.khata")
        with open(path, "wb") as f:
            f.write(b"x" * 100)
        out = io.StringIO()
        with mock.patch.dict(os.environ, {"KHATA_PASSPHRASE": "bad\udcffpass"}), mock.patch("sys.stderr", out):
            rc = khata_decrypt.main([path])
        self.assertEqual(rc, 1)
        self.assertIn("Passphrase contains characters that cannot be encoded", out.getvalue())


if __name__ == "__main__":
    unittest.main(verbosity=2)
