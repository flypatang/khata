#!/usr/bin/env python3
"""Decrypt a Khata backup (.khata) to pretty-printed JSON.

Usage: khata_decrypt.py BACKUP.khata [-o OUT.json]

The passphrase is read with getpass, or from the KHATA_PASSPHRASE environment variable if set.
Needs the `cryptography` package: `pacman -S python-cryptography` or `pip install cryptography`.

File format version 1 (all integers big-endian):
  0  7  magic "KHATA1\n"
  7  1  format version (1)
  8  4  PBKDF2-HMAC-SHA256 iteration count
  12 16 salt
  28 12 AES-GCM nonce
  40 .. AES-256-GCM ciphertext + 16-byte tag, with the 40 header bytes as associated data
Plaintext: gzip of the UTF-8 JSON snapshot.
"""

import argparse
import getpass
import gzip
import hashlib
import io
import json
import os
import sys
import zlib

MAGIC = b"KHATA1\n"
FORMAT_VERSION = 1
HEADER_LEN = 40
MIN_ITERATIONS = 100_000
MAX_ITERATIONS = 10_000_000
MAX_PLAINTEXT = 256 * 1024 * 1024
INSTALL_HINT = "pacman -S python-cryptography   (or: pip install cryptography)"

try:
    from cryptography.exceptions import InvalidTag
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
except ImportError:  # reported by main(); tests skip when this is missing
    AESGCM = None
    InvalidTag = None


class BackupFormatError(Exception):
    """The file is not a Khata backup, or is damaged in a way that is not a wrong passphrase."""


class WrongPassphraseError(Exception):
    """The GCM tag does not verify: wrong passphrase, or the file was altered."""


class DependencyError(Exception):
    """The cryptography package is not installed."""


def decrypt_backup(blob: bytes, passphrase: str) -> bytes:
    """Return the decompressed JSON plaintext of a Khata backup."""
    if len(blob) < HEADER_LEN + 16:
        raise BackupFormatError("file is too short to be a Khata backup")
    if blob[:7] != MAGIC:
        raise BackupFormatError("not a Khata backup (bad magic)")
    if blob[7] != FORMAT_VERSION:
        raise BackupFormatError(f"unsupported backup format version {blob[7]}")
    iterations = int.from_bytes(blob[8:12], "big")
    if not MIN_ITERATIONS <= iterations <= MAX_ITERATIONS:
        raise BackupFormatError(f"iteration count {iterations} is outside the allowed range")
    if AESGCM is None:
        raise DependencyError("the 'cryptography' package is not installed: " + INSTALL_HINT)
    salt = blob[12:28]
    nonce = blob[28:40]
    header = blob[:HEADER_LEN]
    ciphertext = blob[HEADER_LEN:]
    key = hashlib.pbkdf2_hmac("sha256", passphrase.encode("utf-8"), salt, iterations, 32)
    try:
        compressed = AESGCM(key).decrypt(nonce, ciphertext, header)
    except InvalidTag:
        raise WrongPassphraseError("wrong passphrase, or the file is damaged")
    try:
        with gzip.GzipFile(fileobj=io.BytesIO(compressed)) as gz:
            data = gz.read(MAX_PLAINTEXT + 1)
    except (OSError, EOFError, zlib.error) as exc:
        raise BackupFormatError(f"not a valid Khata backup (damaged): decompression failed ({exc})")
    if len(data) > MAX_PLAINTEXT:
        raise BackupFormatError("decompressed backup exceeds 256 MiB")
    return data


def write_private(path: str, text: str) -> None:
    """Create [path] with mode 0600; refuse to overwrite an existing file."""
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as out:
        out.write(text)
        out.write("\n")


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="Decrypt a Khata backup to JSON.")
    parser.add_argument("backup", help="the .khata file")
    parser.add_argument("-o", "--output", help="write JSON here (mode 0600) instead of stdout")
    args = parser.parse_args(argv)

    if AESGCM is None:
        print(f"error: the 'cryptography' package is not installed.\n  Install it with: {INSTALL_HINT}",
              file=sys.stderr)
        return 2
    try:
        with open(args.backup, "rb") as f:
            blob = f.read()
    except OSError as exc:
        print(f"error: cannot read {args.backup}: {exc.strerror}", file=sys.stderr)
        return 1

    passphrase = os.environ.get("KHATA_PASSPHRASE")
    if passphrase is None:
        passphrase = getpass.getpass("Backup passphrase: ")
    try:
        passphrase.encode("utf-8")  # checked here so the failure is reported, not raised
    except UnicodeEncodeError:
        print("error: Passphrase contains characters that cannot be encoded", file=sys.stderr)
        return 1

    try:
        plaintext = decrypt_backup(blob, passphrase)
        document = json.loads(plaintext.decode("utf-8"))
    except WrongPassphraseError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    except BackupFormatError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    except (UnicodeDecodeError, json.JSONDecodeError):
        print("error: decrypted data is not Khata JSON", file=sys.stderr)
        return 1

    text = json.dumps(document, indent=2, ensure_ascii=False)
    if args.output:
        try:
            write_private(args.output, text)
        except FileExistsError:
            print(f"error: {args.output} already exists; not overwriting", file=sys.stderr)
            return 1
        except OSError as exc:
            print(f"error: cannot write {args.output}: {exc.strerror}", file=sys.stderr)
            return 1
    else:
        sys.stdout.write(text + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
