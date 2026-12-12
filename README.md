# Khata

A privacy-focused personal finance manager for Android. Your ledger stays on your phone. The only
thing that ever leaves it is an encrypted backup, sent to a place you choose: a folder, your PC,
or a WebDAV drive such as mailbox.org.

## What it does

- Accounts (cash, bank, card, savings, investment, loan) with running balances
- Income, expense and transfer transactions, with categories, payee and notes
- Monthly budgets per category
- Reports: spending by category and a six-month income/expense trend
- Recurring transactions (rent, salary, subscriptions)
- CSV export and import
- App lock with fingerprint, face or the screen lock
- Encrypted, scheduled backups with restore

## Privacy

- No account, no analytics, no ads, no crash reporting, no Google Play services.
- The app's only network use is the WebDAV backup server you configure. With no WebDAV
  destination set, it never opens a connection.
- Backups are encrypted on the phone with your passphrase (PBKDF2-HMAC-SHA256, 600,000 rounds,
  then AES-256-GCM) before they are written anywhere. The server only ever sees ciphertext.
- Android's own cloud backup and device-to-device transfer are switched off for the app.
- The app is hidden from screenshots and the recent-apps preview.
- The WebDAV password and backup passphrase are stored wrapped by a key in the Android Keystore.

Two things to know:

- **If you forget the backup passphrase, the backups cannot be read by anyone.** Write it down.
- The database on the phone relies on Android's built-in storage encryption. CSV exports are
  plain text.

## Install

Download the latest `khata-VERSION.apk` from the
[Releases page](https://github.com/flypatang/khata/releases/latest) and open it on your phone
(Android 8.0 or newer; you will be asked to allow installing from your browser or file manager).
Releases are signed with a key that never leaves the maintainer's machine; see
[RELEASING.md](RELEASING.md) for the certificate digest and how to check a download.

To build it yourself:

```sh
./gradlew :app:assembleDebug        # needs JDK 21 and the Android SDK (API 37.2)
adb install app/build/outputs/apk/debug/app-debug.apk
```

A debug build and a release are signed with different keys, so one cannot be installed over the
other: uninstall first (back up before you do).

## Backups

Set everything up under **Settings → Backup & restore**: choose a passphrase, pick one or both
destinations, then turn on automatic backups (daily or weekly). Each backup is one file named
like `khata-20261211-193000.khata`; the app keeps the newest N and removes older ones.

### To a folder (and from there to your PC)

Choose any folder on the phone. If that folder is synced by Syncthing (or similar), the backups
arrive on your PC with no server at all.

### To your PC directly

`tools/khata_pc_server.py` is a small receiver with no dependencies beyond Python 3:

```sh
KHATA_PASSWORD='a long password' python3 tools/khata_pc_server.py --dir ~/khata-backups
```

It prints the address to enter in the app, for example `http://192.168.1.20:8080/khata/`, with
user `khata`. Over plain http you must switch on "Allow http on my own network" in the app; the
backup files are still encrypted, but the receiver password crosses your network unprotected. Pass
`--cert` and `--key` to serve https instead. The phone can only reach it while on the same network,
so backups made elsewhere wait until you are home.

### To mailbox.org Drive

In the WebDAV section press **Use mailbox.org**, add the path of a Drive folder to the URL, and
enter your mailbox.org e-mail address and password (an app password if you use two-factor
sign-in). Press **Test connection**. Any other WebDAV server (Nextcloud, for instance) works the
same way.

### Restore

**Settings → Backup & restore → Restore**, from a destination or from a single `.khata` file.
Restoring replaces everything currently in the app.

To read a backup on the PC without the app:

```sh
python3 tools/khata_decrypt.py khata-20261211-193000.khata -o ledger.json   # needs python-cryptography
```

## Development

```sh
./gradlew :core:test            # finance logic, backup format, WebDAV client
python3 tools/test_tools.py     # PC tools
```

The design, the backup file format and the module contracts are in
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## License

[MIT](LICENSE)
