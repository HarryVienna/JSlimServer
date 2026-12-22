import {
  flag,
  mapAlarm,
  mapAlarmSounds,
  mapAlbum,
  mapFavorite,
  mapFeedEntry,
  mapFolderEntry,
  mapTrack,
  num,
  readScanProgress, libraryFavoriteUrl } from './lms-mappers';

/** the texts of missing names: the key itself, with its parameters */
const t = (key: string, params?: Record<string, unknown>) => (params ? `${key}:${JSON.stringify(params)}` : key);

describe('the values of the LMS', () => {
  it('flags: 1, "1", true are on, the rest off', () => {
    expect([flag(1), flag('1'), flag(true)]).toEqual([true, true, true]);
    expect([flag(0), flag('0'), flag(false), flag(undefined)]).toEqual([false, false, false, false]);
  });

  it('numbers as numbers or texts, else the fallback', () => {
    expect(num('12')).toBe(12);
    expect(num(7)).toBe(7);
    expect(num(undefined, 3)).toBe(3);
    expect(num('', 3)).toBe(3);
    expect(num('x', 3)).toBe(3);
  });
});

describe('mapTrack', () => {
  it('no bitrate if the server does not know it', () => {
    expect(mapTrack({ id: 1, bitrate: '128kbps CBR' }, 0, t).bitrate).toBe('128kbps CBR');
    expect(mapTrack({ id: 1, bitrate: '0' }, 0, t).bitrate).toBeUndefined();
    expect(mapTrack({ id: 1, bitrate: 0 }, 0, t).bitrate).toBeUndefined();
  });

  it('numbers as texts become numbers; a song without a title gets the text of a missing one', () => {
    const track = mapTrack({ id: '42', duration: '245.6', tracknum: '3', album_id: '9', samplerate: '44100' }, 0, t);
    expect(track).toMatchObject({ id: 42, duration: 245, tracknum: 3, albumId: 9, sampleRate: 44100 });
    expect(track.title).toBe('msg.unknown-title');
    expect(track.artist).toBe('msg.unknown-artist');
  });

  it('the cover: of the library by its id, else the address of a stream', () => {
    expect(mapTrack({ id: 1, coverid: 'abc' }, 0, t).coverUrl).toBe('/music/abc/cover_300x300_o.jpg');
    expect(mapTrack({ id: 1, artwork_url: 'https://x/logo.png' }, 0, t).coverUrl).toBe('https://x/logo.png');
    expect(mapTrack({ id: 1, coverid: '0' }, 0, t).coverUrl).toBeUndefined();
  });

  it('a stream shows its logo, not the cover of its negative id', () => {
    // status with tag c gives a stream the id of its RemoteTrack as coverid (Perl: RemoteTrack coverid)
    const station = mapTrack({ id: -1, coverid: '-1', artwork_url: '/imageproxy/https%3A%2F%2Fx%2Flogo.png/image.png' }, 0, t);
    expect(station.coverUrl).toBe('/imageproxy/https%3A%2F%2Fx%2Flogo.png/image.png');
    expect(mapTrack({ id: -2, coverid: '-2' }, 0, t).coverUrl).toBe('/music/-2/cover_300x300_o.jpg');
  });

  it('ReplayGain in dB, the type in capitals, without a track number its place in the list', () => {
    const track = mapTrack({ id: 1, replay_gain: '-6.42', type: 'flc' }, 4, t);
    expect(track.trackReplayGain).toBe('-6.42 dB');
    expect(track.contentType).toBe('FLC');
    expect(track.tracknum).toBe(5);
  });

  it('maps track artists and classical contributors with IDs, preserving commas inside a single name', () => {
    const single = mapTrack({ id: 1, artist: 'Earth, Wind & Fire', artist_ids: '42', composer: 'Maurice White', composer_ids: '99' }, 0, t);
    expect(single.artists).toEqual([{ id: 42, name: 'Earth, Wind & Fire' }]);
    expect(single.composers).toEqual([{ id: 99, name: 'Maurice White' }]);

    const multi = mapTrack({ id: 2, artist: 'David Bowie, Brian Eno', artist_ids: '10, 11' }, 0, t);
    expect(multi.artists).toEqual([{ id: 10, name: 'David Bowie' }, { id: 11, name: 'Brian Eno' }]);
  });
});

describe('mapAlbum', () => {
  it('a compilation as "1", the first character without a textkey, no presentation in the model', () => {
    const album = mapAlbum({ id: '7', album: 'blue', compilation: '1', year: '1971' }, 0, t);
    expect(album).toMatchObject({ id: 7, title: 'blue', textkey: 'B', compilation: true, year: 1971 });
    expect(album).not.toHaveProperty('coverGradient');
    expect(mapAlbum({ id: 8 }, 0, t).artist).toBe('msg.various-artists');
  });

  it('maps single and multiple album artists with IDs', () => {
    const single = mapAlbum({ id: 1, album: 'Low', artist: 'Earth, Wind & Fire', artist_id: '5', artists: 'Earth, Wind & Fire', artist_ids: '5' }, 0, t);
    expect(single.artistId).toBe(5);
    expect(single.artists).toEqual([{ id: 5, name: 'Earth, Wind & Fire' }]);

    const collab = mapAlbum({ id: 2, album: 'Heroes', artist: 'David Bowie', artist_id: '10', artists: 'David Bowie,Brian Eno', artist_ids: '10,11' }, 0, t);
    expect(collab.artists).toEqual([{ id: 10, name: 'David Bowie' }, { id: 11, name: 'Brian Eno' }]);
  });
});

describe('mapFolderEntry', () => {
  it('a song is a track with the file name as title, a folder and a playlist have their kind as meta', () => {
    // as the server answers mediafolder … tags:cdsuot: the type as ct, the duration as m:ss (Perl: Track duration)
    const song = mapFolderEntry({ id: 161, filename: '01. New Born.flac', type: 'track', coverid: '4d705d3c',
      duration: '6:02', textkey: '0', url: 'file:///C:/music/01.%20New%20Born.flac', title: '01. New Born.flac',
      ct: 'flc' }, 0, t);
    expect(song).toMatchObject({ id: '161', type: 'track', name: '01. New Born.flac', meta: 'FLC', duration: 362 });
    expect(song.track).toMatchObject({ title: '01. New Born.flac', duration: 362, contentType: 'FLC' });
    expect(mapFolderEntry({ id: 2, type: 'track', filename: 'long.wav', duration: '62:03', ct: 'wav' }, 0, t).duration)
      .toBe(3723);
    const folder = mapFolderEntry({ id: 2, filename: '70er', type: 'folder', coverid: null, duration: '',
      textkey: '7', title: '70er', ct: 'dir' }, 0, t);
    expect(folder).toMatchObject({ meta: 'msg.subfolder', duration: undefined });
    expect(mapFolderEntry({ type: 'zip' }, 2, t)).toMatchObject({ id: '2', type: 'unknown', name: 'msg.entry-n:{"p0":3}' });
  });
});

describe('mapAlarm', () => {
  it('seconds since midnight as HH:MM, the days 0..6, repeat on without a value, shuffle mode 0..2', () => {
    const alarm = mapAlarm({ id: 'a1', time: '25200', dow: '1,2,3,4,5', enabled: '1', shufflemode: '1', volume: '30' }, t);
    expect(alarm).toMatchObject({ time: '07:00', timeSeconds: 25200, days: [1, 2, 3, 4, 5], enabled: true, repeat: true, shuffleMode: 1, volume: 30 });
    expect(alarm.soundName).toBe('msg.current-playlist');
    expect(mapAlarm({ id: 'a2', time: 30600, repeat: 0, shufflemode: 2, url: 'radiobrowser://x' }, t))
      .toMatchObject({ time: '08:30', repeat: false, shuffleMode: 2, soundName: 'radiobrowser://x' });
    expect(mapAlarm({ id: 'a3', time: 0, shufflemode: 9 }, t).shuffleMode).toBe(0);
  });
});

describe('mapAlarmSounds', () => {
  it('grouped by kind in the order of the server, no url is the current playlist', () => {
    expect(mapAlarmSounds([
      { category: 'Aktuelle Wiedergabeliste', title: 'Aktuelle Wiedergabeliste verwenden', singleton: '1' },
      { category: 'Favoriten', title: 'SWR3', url: 'radiobrowser://657b' },
      { category: 'Favoriten', title: 'Bayern 3', url: 'radiobrowser://42' },
      { category: 'Wiedergabelisten', title: 'Morgen', url: 'file:///p/morgen.m3u' }
    ])).toEqual([
      { name: 'Aktuelle Wiedergabeliste', sounds: [{ title: 'Aktuelle Wiedergabeliste verwenden', value: 'CURRENT_PLAYLIST' }] },
      { name: 'Favoriten', sounds: [{ title: 'SWR3', value: 'radiobrowser://657b' }, { title: 'Bayern 3', value: 'radiobrowser://42' }] },
      { name: 'Wiedergabelisten', sounds: [{ title: 'Morgen', value: 'file:///p/morgen.m3u' }] }
    ]);
  });
});

describe('mapFavorite', () => {
  it('a stream, an item of the library, a folder', () => {
    expect(mapFavorite({ id: 'abcdef12.3', name: 'SWR3', url: 'radiobrowser://u', isaudio: 1 }, 0, t))
      .toMatchObject({ id: '3', type: 'radio', subtitle: 'msg.favorite-stream' });
    expect(mapFavorite({ id: 1, name: 'Album', url: 'db:album.title=x', isaudio: 1 }, 0, t))
      .toMatchObject({ type: 'playlist', subtitle: 'msg.favorite-library' });
    expect(mapFavorite({ id: 2, name: 'Jazz', hasitems: 1 }, 0, t)).toMatchObject({ type: 'folder', hasItems: true });
    expect(mapFavorite({ id: 3, url: 'file:///music/a.flac' }, 4, t).title).toBe('msg.favorite-n:{"p0":5}');
  });

  it('the icon of the server as a path, that of a station as its own address', () => {
    expect(mapFavorite({ id: 1, image: 'html/images/radio.png' }, 0, t).iconUrl).toBe('/html/images/radio.png');
    expect(mapFavorite({ id: 1, image: 'https://x/logo.png' }, 0, t).iconUrl).toBe('https://x/logo.png');
    expect(mapFavorite({ id: 1 }, 0, t).iconUrl).toBeUndefined();
  });
});

describe('mapFeedEntry', () => {
  it('the icon of an opened stream, the second line and the bitrate of a list entry', () => {
    expect(mapFeedEntry({ id: '1.0', name: 'SWR3', icon: 'https://x/i.png', isaudio: 1 })).toMatchObject({ image: 'https://x/i.png', isaudio: true, type: 'text' });
    expect(mapFeedEntry({ id: '2', name: 'Pop', hasitems: '1' })).toMatchObject({ type: 'link', hasitems: true });
    expect(mapFeedEntry({ id: '3', line2: 'MP3 128 kbps', bitrate: '128' })).toMatchObject({ line2: 'MP3 128 kbps', bitrate: 128 });
  });
});

describe('readScanProgress', () => {
  it('the per cent of the last step, -1 while the total is not known, not running without rescan', () => {
    expect(readScanProgress({ rescan: '1', steps: 'discovering_files,directory', directory: '40', fullname: 'Scanning' }))
      .toEqual({ running: true, percent: 40, step: 'Scanning' });
    expect(readScanProgress({ rescan: 1, steps: 'discovering_files', discovering_files: -1 }).percent).toBe(-1);
    expect(readScanProgress({ rescan: 1, steps: 'x' }).percent).toBe(-1);
    expect(readScanProgress({ lastscan: '1' } as never).running).toBe(false);
    expect(readScanProgress(null).running).toBe(false);
  });
});

describe('libraryFavoriteUrl', () => {
  it('escapes as the LMS (uri_escape_utf8): spaces, umlauts and & as %XX, unreserved signs as they are', () => {
    expect(libraryFavoriteUrl('album', "Kind of Blue (Legacy Edition) - Miles' Best!"))
      .toBe("db:album.title=Kind%20of%20Blue%20(Legacy%20Edition)%20-%20Miles'%20Best!");
    expect(libraryFavoriteUrl('artist', 'Björk & Friends')).toBe('db:contributor.name=Bj%C3%B6rk%20%26%20Friends');
  });
});
