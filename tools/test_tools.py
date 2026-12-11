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


if __name__ == "__main__":
    unittest.main(verbosity=2)
