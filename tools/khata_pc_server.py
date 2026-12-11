#!/usr/bin/env python3
"""A small WebDAV-subset server for Khata backups.

Serves one flat folder at the URL path /khata/ with PROPFIND, MKCOL (refused), PUT, GET, HEAD,
DELETE, MOVE and OPTIONS. HTTP Basic auth is required on every request. Standard library only.

The password is read from the KHATA_PASSWORD environment variable, never from the command line.
Plain http is supported for the home network; use --cert and --key for https.
"""

import argparse
import base64
import binascii
import hmac
import http.server
import os
import re
import socket
import ssl
import sys
import tempfile
import threading
import time
import urllib.parse
from email.utils import formatdate
from xml.sax.saxutils import escape

COLLECTION = "/khata/"
MAX_BODY = 512 * 1024 * 1024
MIN_PASSWORD = 8
CHUNK = 64 * 1024
REALM = "khata"
MAX_CONCURRENT = 32          # request handlers running at once; extra connections get 503
REQUEST_DEADLINE = 15 * 60   # seconds allowed for one request, body included; then 408
AUTH_FAIL_LIMIT = 5          # failed attempts from one IP ...
AUTH_FAIL_WINDOW = 300       # ... within this many seconds block that IP (429, Retry-After)
AUTH_MAX_TRACKED = 1024      # cap on the number of IPs remembered by the auth throttle
TEMP_PREFIX = ".put-"        # PUT writes to <TEMP_PREFIX><8 random chars><TEMP_SUFFIX> first
TEMP_SUFFIX = ".tmp"
_TEMP_NAME = re.compile(re.escape(TEMP_PREFIX) + "[a-z0-9_]{8}" + re.escape(TEMP_SUFFIX))


class RequestError(Exception):
    def __init__(self, status, headers=()):
        super().__init__(status)
        self.status = status
        self.headers = list(headers)


def validate_name(name):
    """Reject names that could escape the folder or that are otherwise unsafe."""
    if (
        not name
        or "/" in name
        or "\\" in name
        or "\0" in name
        or name.startswith(".")
        or any(ord(c) < 32 for c in name)
    ):
        raise RequestError(400)
    return name


def name_from_path(raw_path):
    """Map a request target to a file name, or None for the collection.

    Raises RequestError for anything outside /khata/.
    """
    path = raw_path.split("?", 1)[0]
    if path in ("/khata", COLLECTION):
        return None
    prefix = COLLECTION
    if not path.startswith(prefix):
        raise RequestError(404)
    segment = path[len(prefix):]
    if "/" in segment:
        raise RequestError(400)
    try:
        name = urllib.parse.unquote(segment, errors="strict")
    except UnicodeDecodeError:
        raise RequestError(400)
    return validate_name(name)


def destination_name(value):
    """Map a Destination header (full URL or absolute path) to a file name."""
    if value.startswith(("http://", "https://")):
        path = urllib.parse.urlsplit(value).path
    else:
        path = value.split("?", 1)[0]
    if not path.startswith("/"):
        raise RequestError(400)
    name = name_from_path(path)
    if name is None:
        raise RequestError(403)
    return name


def _inside(real, root):
    return real == root or real.startswith(root + os.sep)


def remove_stale_temp_files(root):
    """Delete leftover PUT temp files from an earlier run. Only regular files with the exact
    temp name are removed; symlinks and anything else are left alone. Returns the count removed."""
    removed = 0
    for entry in os.scandir(root):
        if not _TEMP_NAME.fullmatch(entry.name) or not entry.is_file(follow_symlinks=False):
            continue
        try:
            os.remove(entry.path)
            removed += 1
        except OSError:
            pass
    return removed


class AuthThrottle:
    """Failed Basic-auth attempts per client IP: a sliding window, lock-protected, size-capped."""

    def __init__(self):
        self._lock = threading.Lock()
        self._failures = {}  # ip -> list of monotonic timestamps of recent failures (never empty)

    @staticmethod
    def _recent(times, now):
        return [t for t in times if now - t < AUTH_FAIL_WINDOW]

    def is_blocked(self, ip, now=None):
        now = time.monotonic() if now is None else now
        with self._lock:
            times = self._recent(self._failures.get(ip, []), now)
            if times:
                self._failures[ip] = times
            else:
                self._failures.pop(ip, None)
            return len(times) >= AUTH_FAIL_LIMIT

    def record_failure(self, ip, now=None):
        now = time.monotonic() if now is None else now
        with self._lock:
            if ip not in self._failures and len(self._failures) >= AUTH_MAX_TRACKED:
                self._make_room(now)
            times = self._recent(self._failures.get(ip, []), now)
            times.append(now)
            self._failures[ip] = times

    def clear(self, ip):
        with self._lock:
            self._failures.pop(ip, None)

    def _make_room(self, now):
        # Forget expired entries; if still full, evict the IP whose newest failure is oldest.
        for ip in list(self._failures):
            times = self._recent(self._failures[ip], now)
            if times:
                self._failures[ip] = times
            else:
                del self._failures[ip]
        if len(self._failures) >= AUTH_MAX_TRACKED:
            oldest = min(self._failures, key=lambda k: self._failures[k][-1])
            del self._failures[oldest]


class KhataServer(http.server.ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True


class KhataHandler(http.server.BaseHTTPRequestHandler):
    server_version = "khata-pc"
    sys_version = ""
    timeout = 60

    # ----- plumbing -------------------------------------------------------

    def setup(self):
        # The concurrency slot is taken before the TLS handshake so refused clients cost little.
        self.khata_slot = self.server.khata_slots.acquire(blocking=False)
        try:
            if getattr(self.server, "khata_tls", False):
                self.request.settimeout(self.timeout)
                self.request.do_handshake()
            super().setup()
        except BaseException:
            self._release_slot()
            raise

    def handle(self):
        if not self.khata_slot:
            self.close_connection = True
            self.wfile.write(b"HTTP/1.1 503 Service Unavailable\r\nRetry-After: 5\r\n"
                             b"Content-Length: 0\r\nConnection: close\r\n\r\n")
            return
        super().handle()

    def finish(self):
        try:
            super().finish()
        finally:
            self._release_slot()

    def _release_slot(self):
        if getattr(self, "khata_slot", False):
            self.khata_slot = False
            self.server.khata_slots.release()

    def handle_one_request(self):
        self.khata_deadline = time.monotonic() + REQUEST_DEADLINE
        super().handle_one_request()

    def log_request(self, code="-", size="-"):
        # One line per request: client, method, path, status. Headers (incl. Authorization) are never logged.
        sys.stderr.write(
            f"{self.client_address[0]} {self.command or '-'} {ascii(self.path)} {code}\n"
        )

    def log_message(self, format, *args):
        pass

    @property
    def root(self):
        return self.server.khata_root

    def _authorized(self):
        scheme, sep, token = self.headers.get("Authorization", "").partition(" ")
        if not sep or scheme.lower() != "basic":
            return False
        try:
            raw = base64.b64decode(token.strip(), validate=True).decode("utf-8")
        except (ValueError, binascii.Error, UnicodeDecodeError):
            return False
        user, sep, password = raw.partition(":")
        if not sep:
            return False
        user_ok = hmac.compare_digest(user.encode("utf-8"), self.server.khata_user.encode("utf-8"))
        pass_ok = hmac.compare_digest(
            password.encode("utf-8"), self.server.khata_password.encode("utf-8")
        )
        return user_ok and pass_ok

    def _start(self, status, headers=(), length=0):
        self.send_response(status)
        for key, value in headers:
            self.send_header(key, value)
        self.send_header("Content-Length", str(length))
        self.end_headers()

    def _run(self, handler):
        try:
            ip = self.client_address[0]
            throttle = self.server.khata_throttle
            # A blocked client is refused before its credentials are even looked at.
            if throttle.is_blocked(ip):
                self.close_connection = True
                self._start(429, [("Retry-After", str(AUTH_FAIL_WINDOW))])
                return
            if not self._authorized():
                throttle.record_failure(ip)
                self._start(401, [("WWW-Authenticate", f'Basic realm="{REALM}"')])
                return
            throttle.clear(ip)
            handler()
        except RequestError as exc:
            if exc.status in (408, 413):
                self.close_connection = True  # the request body was not fully read
            self._start(exc.status, exc.headers)
        except OSError as exc:
            sys.stderr.write(f"I/O error handling {self.command}: {type(exc).__name__}\n")
            try:
                self._start(500)
            except OSError:
                pass

    def _existing_file(self, name):
        """Path of an existing regular file inside the folder, or None. Symlinks out are refused."""
        path = os.path.join(self.root, name)
        real = os.path.realpath(path)
        if not _inside(real, self.root):
            return None
        if not os.path.isfile(real):
            return None
        return path

    # ----- methods --------------------------------------------------------

    def do_OPTIONS(self):
        self._run(lambda: self._start(200, [
            ("DAV", "1"),
            ("Allow", "OPTIONS, PROPFIND, MKCOL, PUT, GET, HEAD, DELETE, MOVE"),
            ("MS-Author-Via", "DAV"),
        ]))

    def do_PROPFIND(self):
        self._run(self._propfind)

    def _propfind(self):
        depth = self.headers.get("Depth", "1").strip()
        if depth not in ("0", "1"):
            raise RequestError(403)
        name = name_from_path(self.path)
        entries = []
        if name is None:
            st = os.stat(self.root)
            entries.append(self._prop_xml(COLLECTION, True, 0, st.st_mtime))
            if depth == "1":
                for entry in sorted(os.scandir(self.root), key=lambda e: e.name):
                    if entry.name.startswith("."):
                        continue
                    try:
                        entry.name.encode("utf-8")
                    except UnicodeEncodeError:
                        continue  # undecodable file name: cannot be written into an XML href
                    path = self._existing_file(entry.name)
                    if path is None:
                        continue
                    st = os.stat(path)
                    href = COLLECTION + urllib.parse.quote(entry.name, safe="")
                    entries.append(self._prop_xml(href, False, st.st_size, st.st_mtime))
        else:
            path = self._existing_file(name)
            if path is None:
                raise RequestError(404)
            st = os.stat(path)
            href = COLLECTION + urllib.parse.quote(name, safe="")
            entries.append(self._prop_xml(href, False, st.st_size, st.st_mtime))
        body = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<D:multistatus xmlns:D="DAV:">\n'
            + "\n".join(entries)
            + "\n</D:multistatus>\n"
        ).encode("utf-8")
        self._start(207, [("Content-Type", 'application/xml; charset="utf-8"')], len(body))
        self.wfile.write(body)

    @staticmethod
    def _prop_xml(href, is_collection, size, mtime):
        if is_collection:
            rtype = "<D:resourcetype><D:collection/></D:resourcetype>"
            extra = ""
        else:
            rtype = "<D:resourcetype/>"
            extra = f"<D:getcontentlength>{size}</D:getcontentlength>"
        return (
            "<D:response>"
            f"<D:href>{escape(href)}</D:href>"
            "<D:propstat><D:prop>"
            f"{rtype}{extra}"
            f"<D:getlastmodified>{formatdate(mtime, usegmt=True)}</D:getlastmodified>"
            "</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>"
            "</D:response>"
        )

    def do_MKCOL(self):
        def handler():
            try:
                is_folder = name_from_path(self.path) is None
            except RequestError:
                is_folder = False
            # The folder always exists (405); nothing else may be created (403).
            raise RequestError(405 if is_folder else 403)
        self._run(handler)

    def do_PUT(self):
        self._run(self._put)

    def _put(self):
        name = name_from_path(self.path)
        if name is None:
            raise RequestError(405)
        if self.headers.get("Transfer-Encoding") or self.headers.get("Content-Length") is None:
            raise RequestError(411)
        raw_length = self.headers["Content-Length"]
        if not re.fullmatch(r"[0-9]+", raw_length):  # ASCII digits only: no sign, space or underscore
            raise RequestError(400)
        length = int(raw_length)
        if length > MAX_BODY:
            raise RequestError(413)
        target = os.path.join(self.root, name)
        if os.path.isdir(target):
            raise RequestError(403)
        # Written to a hidden temp file in the same folder, then renamed into place, so a dropped
        # connection never leaves a truncated file under the real name. os.replace replaces a
        # symlink itself rather than following it.
        fd, tmp = tempfile.mkstemp(prefix=TEMP_PREFIX, suffix=TEMP_SUFFIX, dir=self.root)
        try:
            remaining = length
            with os.fdopen(fd, "wb") as out:
                while remaining:
                    if time.monotonic() >= self.khata_deadline:
                        raise RequestError(408)
                    chunk = self.rfile.read(min(CHUNK, remaining))
                    if not chunk:
                        raise RequestError(400)
                    out.write(chunk)
                    remaining -= len(chunk)
                out.flush()
                os.fsync(out.fileno())
            existed = os.path.lexists(target)
            os.replace(tmp, target)
        except BaseException:
            try:
                os.unlink(tmp)
            except OSError:
                pass
            raise
        self._start(204 if existed else 201)

    def do_GET(self):
        self._run(lambda: self._get(send_body=True))

    def do_HEAD(self):
        self._run(lambda: self._get(send_body=False))

    def _get(self, send_body):
        name = name_from_path(self.path)
        if name is None:
            raise RequestError(405)
        path = self._existing_file(name)
        if path is None:
            raise RequestError(404)
        # Open before any status line is written: if the file vanished meanwhile, this is a clean 404.
        try:
            src = open(path, "rb")
        except OSError:
            raise RequestError(404)
        with src:
            st = os.fstat(src.fileno())
            self._start(200, [
                ("Content-Type", "application/octet-stream"),
                ("Last-Modified", formatdate(st.st_mtime, usegmt=True)),
            ], st.st_size)
            if send_body:
                while True:
                    chunk = src.read(CHUNK)
                    if not chunk:
                        break
                    self.wfile.write(chunk)

    def do_DELETE(self):
        def handler():
            name = name_from_path(self.path)
            if name is None:
                raise RequestError(405)
            path = self._existing_file(name)
            if path is None:
                raise RequestError(404)
            os.remove(path)
            self._start(204)
        self._run(handler)

    def do_MOVE(self):
        self._run(self._move)

    def _move(self):
        source = name_from_path(self.path)
        if source is None:
            raise RequestError(403)
        destination_header = self.headers.get("Destination")
        if not destination_header:
            raise RequestError(400)
        dest = destination_name(destination_header)
        overwrite = self.headers.get("Overwrite", "T").strip().upper()
        if overwrite not in ("T", "F"):
            raise RequestError(400)
        src_path = self._existing_file(source)
        if src_path is None:
            raise RequestError(404)
        if dest == source:
            raise RequestError(403)
        dst_path = os.path.join(self.root, dest)
        if os.path.isdir(dst_path):
            raise RequestError(403)
        existed = os.path.lexists(dst_path)
        if existed and overwrite == "F":
            raise RequestError(412)
        os.replace(src_path, dst_path)
        self._start(204 if existed else 201)


def make_server(root, user, password, host="127.0.0.1", port=0, cert=None, key=None):
    """Build (but do not start) a server for the folder [root]. Port 0 picks a free port."""
    os.makedirs(root, exist_ok=True)
    remove_stale_temp_files(root)
    server = KhataServer((host, port), KhataHandler)
    server.khata_root = os.path.realpath(root)
    server.khata_user = user
    server.khata_password = password
    server.khata_tls = False
    server.khata_slots = threading.BoundedSemaphore(MAX_CONCURRENT)
    server.khata_throttle = AuthThrottle()
    if cert:
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.minimum_version = ssl.TLSVersion.TLSv1_2
        context.load_cert_chain(cert, key)
        # Handshake happens in the handler thread (see KhataHandler.setup), not in accept().
        server.socket = context.wrap_socket(server.socket, server_side=True,
                                            do_handshake_on_connect=False)
        server.khata_tls = True
    return server


def lan_address():
    """Best-effort LAN address of this machine (no packets are sent)."""
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.connect(("10.255.255.255", 1))
            return probe.getsockname()[0]
    except OSError:
        return "127.0.0.1"


def parse_args(argv=None):
    parser = argparse.ArgumentParser(description="Serve a folder of Khata backups over WebDAV.")
    parser.add_argument("--dir", required=True, help="folder that holds the backups (created if missing)")
    parser.add_argument("--host", default="0.0.0.0", help="address to listen on (default 0.0.0.0)")
    parser.add_argument("--port", type=int, default=8080, help="port to listen on (default 8080)")
    parser.add_argument("--user", default="khata", help="user name for HTTP Basic auth (default khata)")
    parser.add_argument("--cert", help="PEM certificate chain: serve HTTPS")
    parser.add_argument("--key", help="PEM private key for --cert")
    args = parser.parse_args(argv)
    if bool(args.cert) != bool(args.key):
        parser.error("--cert and --key must be given together")
    return args


def main(argv=None):
    args = parse_args(argv)
    password = os.environ.get("KHATA_PASSWORD")
    if not password:
        print("error: set the KHATA_PASSWORD environment variable before starting "
              "(at least 8 characters). It is not accepted on the command line.", file=sys.stderr)
        return 2
    if len(password) < MIN_PASSWORD:
        print(f"error: KHATA_PASSWORD must be at least {MIN_PASSWORD} characters.", file=sys.stderr)
        return 2
    if not args.user:
        print("error: --user must not be empty.", file=sys.stderr)
        return 2

    server = make_server(args.dir, args.user, password, args.host, args.port, args.cert, args.key)
    scheme = "https" if args.cert else "http"
    port = server.server_address[1]
    shown_host = lan_address() if args.host in ("0.0.0.0", "::") else args.host
    print(f"Serving {server.khata_root} as user {args.user!r}.")
    print(f"Enter this in the Khata app as the backup folder URL:")
    print(f"    {scheme}://{shown_host}:{port}{COLLECTION}")
    if not args.cert:
        print("Plain http: the app needs its 'allow http on my own network' option. The backup files "
              "themselves are already encrypted, so only the password travels in the clear; "
              "use --cert/--key for https.")
        print("Recommendation: restart with --cert and --key to serve https instead of plain http.")
    print("Press Ctrl+C to stop.")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
