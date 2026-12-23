# Signing key — Flash

`flash-signing.tar.gz.gpg` is the AES-256 encrypted archive of this app's signing key. Every future version has to be signed with this key or Android refuses to install it over an existing copy.

**The passphrase is in the vault**, entry `Flash signing key`. It is not written anywhere in this repo.

A second copy of the archive sits on Google Drive, `Flash-backup` folder, account `eslammabdelqaderr@gmail.com`:
https://drive.google.com/drive/folders/1ueC0exCAHJdEq9qFPGdkQMYBNd3ZMo-F

## What is inside

- `flash.jks` — the keystore (alias `flash`, RSA 2048, valid 30 years)
- `KEYINFO.txt` — package name, alias, keystore and key passwords, keystore SHA-256, certificate SHA-256

## Restore

```
gpg --decrypt flash-signing.tar.gz.gpg > flash-signing.tar.gz
tar xzf flash-signing.tar.gz            # flash.jks + KEYINFO.txt
mkdir -p keystore
cp flash.jks keystore/flash.jks
grep -m1 '^store password: ' KEYINFO.txt | sed 's/^store password: //' > keystore/pass.txt
./build.sh
```

Then confirm the rebuild carries the same certificate:

```
apksigner verify --print-certs out/Flash-1.0.1.apk
# SHA-256 digest: 952799f201b114b5eaa1e26c3661f9f90716156ddec6fa04dabbe1465b437ba8
```

That digest is the identity of the key. If a rebuild shows a different one, it was signed with the wrong keystore and will not install over the current app.
