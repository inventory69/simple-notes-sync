# Store metadata

Texts, changelogs and images for the store listings, in English (`en-US`) and German (`de-DE`).

F-Droid reads this folder by itself, always from the newest release tag. A change shows up there with the next release, no merge request needed. Google Play does not read it: the deploy workflow only uploads the changelog, texts and images are uploaded separately.

| File | Limit |
|---|---|
| `title.txt` | 50 characters, 30 on Google Play |
| `short_description.txt` | 80 characters |
| `full_description.txt` | 4000 characters |
| `changelogs/<versionCode>.txt` | 500 characters |
| `images/icon.png` | 512 x 512 |
| `images/featureGraphic.png` | 1024 x 500 |
| `images/phoneScreenshots/` | 8 images, 1080 x 1920 |
