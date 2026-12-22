# External programs

The server converts audio with **ffmpeg** (docs/architektur.md, decision E5). The builds are not in Git (GitHub
rejects files over 100 MB, see `.gitignore`); put them here, one folder per platform:

| Folder | Platform | Source |
|---|---|---|
| `Windows_x86_64/` | Windows 64 bit | <https://www.gyan.dev/ffmpeg/builds/> — "essentials" build (currently 9.0.2) |
| `Linux_x86_64/` | Linux 64 bit | e.g. <https://johnvansickle.com/ffmpeg/> (static build) |
| `Linux_aarch64/` | Linux ARM 64 (Raspberry Pi 4/5) | e.g. <https://johnvansickle.com/ffmpeg/> (arm64 static build) |
| `macOS_arm64/`, `macOS_x86_64/` | macOS | e.g. <https://evermeet.cx/ffmpeg/> |

Needed: `ffmpeg` (`ffmpeg.exe` on Windows); `ffprobe` is optional. The build must decode AAC, ALAC, MP3, FLAC,
Vorbis, Opus, WMA and encode MP3 (`libmp3lame`) and FLAC.

The server looks for ffmpeg in this order: the server setting `ffmpegPath`, then `bin/<OS>_<arch>/` here, then the
`PATH`.
