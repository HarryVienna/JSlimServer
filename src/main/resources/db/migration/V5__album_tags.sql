-- What the file of a track says about its album: the album is made from all its tracks, so every track keeps it. Until
-- its file is read again a track has the values of its album. The next scan reads every file again (scanned_files is
-- what was known about them); the tracks keep their ids. An album one of whose tracks came, changed or went is
-- outdated until it is made anew.

alter table tracks add column album_compilation boolean;
alter table tracks add column album_discs integer;
alter table tracks add column album_sort varchar;
alter table tracks add column album_musicbrainz_id varchar(40);
alter table tracks add column album_replay_gain float(24);
alter table tracks add column album_replay_peak float(24);

update tracks t set
    album_compilation = (select a.compilation from albums a where a.id = t.album),
    album_discs = (select a.discc from albums a where a.id = t.album),
    album_sort = (select a.titlesort from albums a where a.id = t.album),
    album_musicbrainz_id = (select a.musicbrainz_id from albums a where a.id = t.album),
    album_replay_gain = (select a.replay_gain from albums a where a.id = t.album),
    album_replay_peak = (select a.replay_peak from albums a where a.id = t.album)
where t.album is not null;

alter table albums add column outdated boolean default false not null;
create index albumsOutdatedIndex on albums (outdated);

delete from scanned_files;
