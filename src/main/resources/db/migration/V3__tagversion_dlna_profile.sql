-- The tag version and the DLNA profile of a track (Perl: tracks.tagversion, tracks.dlna_profile; Slim::Formats::*
-- TAGVERSION, DLNA_PROFILE from Audio::Scan). Filled by the scan: a library scanned before stays without them until a
-- full rescan (migration/DESIGN_CLI.md 10).

alter table tracks add column tagversion varchar(255);
alter table tracks add column dlna_profile varchar(32);
