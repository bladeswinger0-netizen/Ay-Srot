# Push from an Android phone (Termux)

Download `ay-srot.zip` to the phone's Downloads folder first.

## 1. One-time setup
```bash
pkg update && pkg install git gh unzip
termux-setup-storage          # tap Allow
gh auth login --web -s workflow
gh auth setup-git
```
Choose GitHub.com and HTTPS. The `workflow` permission is needed to upload the build file.

## 2. Unzip and push
```bash
cd ~
unzip ~/storage/downloads/ay-srot.zip
cd ay-srot
git init -b main
git config user.name "$(gh api user -q .login)"
git config user.email "$(gh api user -q '"\(.id)+\(.login)@users.noreply.github.com"')"
git add -A
git commit -m "AY+ Srot 0.1.0"
gh repo create ay-srot --public --source=. --push
```
The `noreply` address keeps your real email out of the public history.

## 3. Watch the build
```bash
gh run watch
```
Two jobs run: `test` and `build`.

- **Passed:** open the repo in a browser, then Actions, the latest run, Artifacts, `ay-srot-apk`.
  Unzip it and install the APK.
- **Failed:** get the error lines with `gh run view --log-failed | tail -n 80`
