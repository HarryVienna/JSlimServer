-- The column urlmd5 of tracks and folders is gone (review R3-23, WP26, 28.11.2026): it was only written, never read.
-- Perl reads it for tracks_persistent and the FullTextSearch plugin; no client sees it. The statistics planned for
-- Java (migration/DESIGN_STATISTICS.md) take the URL as their key.

drop index if exists urlmd5Index;
alter table tracks drop column urlmd5;
alter table folders drop column urlmd5;
