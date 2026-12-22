# Display fonts

The fonts of the players' displays, unchanged from Logitech Media Server 8.3.0 (`Graphics/` of the LMS,
migration/DESIGN_RENDERER.md):

- `*.font.bmp` — the bitmap fonts (`Slim::Display::Lib::Fonts`): monochrome BMP, one font per file and display
  line (`.1` top, `.2` bottom, `.3` third line). Part of the LMS, GPL v2 like the LMS. Replace or add a file to change
  a font; the server reads them at start.
- `CODE2000.TTF` with `CODE2000.HTM` — the TrueType font the LMS draws characters above 255 with (James Kass,
  shareware; "may be copied and distributed freely, provided that the contents are intact and unaltered" — kept
  unaltered with its description, as the LMS ships it).

`corefonts.bin` (Perl's prebuilt font cache) and `FreeSans.ttf` (not used by the display) are not taken over.
