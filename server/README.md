# WebDAV server

A minimal WebDAV server for notedav (formerly Simple Notes Sync), based on [hacdias/webdav](https://github.com/hacdias/webdav). Any other WebDAV server works too, this one is just the shortest way to get started.

## Setup

```bash
cp config.yml.example config.yml
mkdir notes-data
sudo chown 1000:1000 notes-data
```

The server runs as user 1000 and needs to own the folder it writes to.

The password is stored as a hash. Run this, type your password and press Enter (there is no prompt):

```bash
docker run --rm -i ghcr.io/hacdias/webdav:v6 bcrypt
```

Open `config.yml` and replace `PASTE_HASH_HERE` under `users:` with the output. Keep `{bcrypt}` and the single quotes:

```yaml
    password: '{bcrypt}$2a$10$...'
```

The container does not start without a valid hash. `config.yml` is in `.gitignore`, so it stays out of git.

```bash
docker compose up -d
```

Check that it answers (expects `207 Multi-Status`, a wrong password gives `401`):

```bash
curl -u noteuser:YOUR_PASSWORD -X PROPFIND -H "Depth: 1" http://localhost:8080/
```

In the app, enter `http://SERVER-IP:8080/` as the server URL.

## Port

The server listens on 8080. To change it, create `.env` in this folder:

```env
WEBDAV_PORT=9090
```

## Day to day

```bash
docker compose logs -f                          # logs
docker compose pull && docker compose up -d     # update
docker compose down                             # stop
```

## Upgrading from v5

Version 6 of the server came out on 9 December 2026. It only accepts hashed passwords and no longer runs as root. If you set this up earlier and then updated, the container keeps restarting or uploads fail with `404`. Your notes are not affected: they are still in `notes-data/` and on your phone.

1. Get the current files with `git pull`. If you use your own `docker-compose.yml`, set the image to `ghcr.io/hacdias/webdav:v6` there.
2. Create a hash of your existing password as described in [Setup](#setup) and put it into `config.yml` as `password: '{bcrypt}...'`.
3. Hand the files to user 1000 and start the new version:

   ```bash
   sudo chown -R 1000:1000 notes-data config.yml
   docker compose pull && docker compose up -d
   ```

Nothing changes in the app, you keep using the same password.

If you had CORS enabled, rename `allowed_hosts` to `allowed_origins`. All other changes are in the [release notes of v6](https://github.com/hacdias/webdav/releases/tag/v6.0.0).

## Data and backup

The notes are plain files in `./notes-data/`: JSON in `notes/`, images in `notes-assets/` and, if you turned them on, Markdown copies in `notes-md/`. To back them up, copy the folder:

```bash
tar -czf notes-backup-$(date +%Y%m%d).tar.gz notes-data/
```

## HTTPS

The container speaks plain HTTP. That is fine inside your home network. The app refuses `http://` for anything else, so for access from outside put a reverse proxy with a certificate in front of it. With Caddy, for example:

```
notes.example.com {
    reverse_proxy localhost:8080
}
```

Then use `https://notes.example.com/` in the app.

## Conflict detection does not depend on the server

Before uploading, the app lists the folder and compares the E-Tags itself, which works with any WebDAV server. Servers that honor `If-Match` (this one since v6, Nextcloud, ownCloud) get it as an extra safeguard and answer `412` if the file changed in the meantime.
