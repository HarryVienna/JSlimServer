import type { SettingAnswer } from '../models/settings-schema';
import type {
  AlarmEntry,
  AlarmSoundGroup,
  AlbumItem,
  ArtistItem,
  ContributorRef,
  FavoriteStation,
  FolderEntry,
  GenreItem,
  MenuEntry,
  PlaylistItem,
  PluginInfo,
  TrackItem
} from '../models/lms.models';
import type {
  LmsFlag,
  LmsNumber,
  RawAlarm,
  RawAlarmSound,
  RawAlbum,
  RawArtist,
  RawFeedItem,
  RawFolderEntry,
  RawGenre,
  RawPlaylist,
  RawPlugin,
  RawSettingAnswer,
  RawRescanProgress,
  RawTrack
} from './lms-raw';

/**
 * The answers of the server into the models of the WebUI: pure functions, no service — the texts of names that
 * are missing (Unknown title …) come as a function, so they are tested without Angular.
 */
export type Texts = (key: string, params?: Record<string, unknown>) => string;

/** a flag of the LMS: 1, "1", true */
export function flag(value: LmsFlag | undefined): boolean {
  return value === 1 || value === '1' || value === true;
}

/** a number of the LMS, else the fallback */
export function num(value: LmsNumber | undefined, fallback = 0): number {
  const n = Number(value);
  return value === undefined || value === '' || Number.isNaN(n) ? fallback : n;
}

/** the address of a cover at a size (ArtworkController: /music/{id}/cover_{size}x{size}_o.jpg); none without an id */
export function coverUrl(id: LmsNumber | undefined, size = 300): string | undefined {
  if (!id || id === '0' || id === 0) return undefined;
  return `/music/${id}/cover_${size}x${size}_o.jpg`;
}

/** the first character as the LMS sorts by it, when the server sends no textkey */
function firstChar(textkey: string | undefined, name: string): string {
  return String(textkey ?? name.charAt(0) ?? '#').toUpperCase();
}

/** pairs LMS contributor names with their comma-separated IDs without splitting single names that contain commas */
function parseContributors(
  names: string | undefined,
  ids: LmsNumber | undefined,
  singleId?: LmsNumber,
  separator = ', '
): ContributorRef[] | undefined {
  const trimmed = names?.trim();
  if (!trimmed) return undefined;
  const idList = ids !== undefined && ids !== ''
    ? String(ids).split(',').map(s => Number(s.trim())).filter(n => Number.isFinite(n) && n > 0)
    : [];
  if (idList.length === 1) {
    return [{ id: idList[0], name: trimmed }];
  }
  if (idList.length > 1) {
    const parts = trimmed.split(separator).map(s => s.trim()).filter(Boolean);
    if (parts.length === idList.length) {
      return parts.map((name, i) => ({ id: idList[i], name }));
    }
    return [{ id: idList[0], name: trimmed }];
  }
  const fallback = num(singleId, 0);
  return fallback > 0 ? [{ id: fallback, name: trimmed }] : undefined;
}

export function mapTrack(raw: RawTrack, index: number, t: Texts): TrackItem {
  const id = num(raw.id, index);
  // the image of a stream first (its logo; Perl/SqueezePlay: artwork_url becomes the icon): a stream's coverid is the
  // id of its RemoteTrack, which has no cover (the server's placeholder)
  const cover = (typeof raw.artwork_url === 'string' && raw.artwork_url.length > 0 ? raw.artwork_url : undefined)
    ?? coverUrl(raw.coverid ?? raw.artwork_track_id);
  const comment = raw.comment ?? raw.comments;
  const artistName = raw.artist ?? raw.albumartist;
  return {
    id,
    title: String(raw.title ?? raw.remote_title ?? t('msg.unknown-title')),
    artist: String(artistName ?? t('msg.unknown-artist')),
    artists: parseContributors(artistName, raw.artist_ids, raw.artist_id),
    album: String(raw.album ?? ''),
    albumId: num(raw.album_id),
    duration: Math.floor(num(raw.duration)),
    tracknum: raw.tracknum !== undefined ? num(raw.tracknum) : index + 1,
    disc: raw.disc !== undefined ? num(raw.disc) : undefined,
    disccount: raw.disccount !== undefined ? num(raw.disccount) : undefined,
    year: raw.year ? num(raw.year) : undefined,
    genre: raw.genre ? String(raw.genre) : undefined,
    composer: raw.composer ? String(raw.composer) : undefined,
    composers: parseContributors(raw.composer, raw.composer_ids),
    conductor: raw.conductor ? String(raw.conductor) : undefined,
    conductors: parseContributors(raw.conductor, raw.conductor_ids),
    band: raw.band ? String(raw.band) : undefined,
    bands: parseContributors(raw.band, raw.band_ids),
    albumArtist: raw.albumartist ? String(raw.albumartist) : undefined,
    contentType: raw.type ? String(raw.type).toUpperCase() : undefined,
    // "0": the server does not know it (a stream that was never open)
    bitrate: raw.bitrate && raw.bitrate !== '0' ? String(raw.bitrate) : undefined,
    sampleRate: raw.samplerate ? num(raw.samplerate) : undefined,
    sampleSize: raw.samplesize ? num(raw.samplesize) : undefined,
    fileSize: raw.filesize ? num(raw.filesize) : undefined,
    url: raw.url ? String(raw.url) : undefined,
    trackReplayGain: raw.replay_gain !== undefined ? `${raw.replay_gain} dB` : undefined,
    albumReplayGain: raw.album_replay_gain !== undefined ? `${raw.album_replay_gain} dB` : undefined,
    comment: comment ? String(comment) : undefined,
    coverUrl: cover
  };
}

export function mapAlbum(raw: RawAlbum, index: number, t: Texts): AlbumItem {
  const title = String(raw.album ?? raw.title ?? t('msg.unknown-album'));
  const artist = String(raw.artist ?? t('msg.various-artists'));
  const artistId = num(raw.artist_id, 0) || undefined;
  const artists = parseContributors(raw.artists, raw.artist_ids, artistId, ',')
    ?? (artistId ? [{ id: artistId, name: artist }] : undefined);
  return {
    id: num(raw.id, index),
    title,
    textkey: firstChar(raw.textkey, title),
    artist,
    artistId,
    artists,
    year: num(raw.year),
    genre: '',
    compilation: flag(raw.compilation),
    coverUrl: coverUrl(raw.artwork_track_id),
    tracks: []
  };
}

export function mapArtist(raw: RawArtist, index: number, t: Texts): ArtistItem {
  const name = String(raw.artist ?? t('msg.unknown-artist'));
  return { id: num(raw.id, index), name, textkey: firstChar(raw.textkey, name) };
}

export function mapGenre(raw: RawGenre, index: number, t: Texts): GenreItem {
  const name = String(raw.genre ?? t('msg.unknown-genre'));
  return { id: num(raw.id, index), name, textkey: firstChar(raw.textkey, name) };
}

export function mapPlaylist(raw: RawPlaylist, index: number): PlaylistItem {
  const title = String(raw.playlist ?? raw.title ?? `Playlist ${index + 1}`);
  return { id: num(raw.id, index), title, url: raw.url ? String(raw.url) : undefined, textkey: firstChar(raw.textkey, title) };
}

export function mapFolderEntry(raw: RawFolderEntry, index: number, t: Texts): FolderEntry {
  const type: FolderEntry['type'] =
    raw.type === 'folder' || raw.type === 'track' || raw.type === 'playlist' ? raw.type : 'unknown';
  const name = String(raw.filename ?? raw.title ?? t('msg.entry-n', { p0: index + 1 }));
  const duration = clockSeconds(raw.duration);
  return {
    id: String(raw.id ?? index),
    name,
    type,
    meta: type === 'folder' ? t('msg.subfolder') : type === 'playlist' ? t('msg.playlist')
      : raw.ct ? raw.ct.toUpperCase() : t('msg.audio-file'),
    duration,
    url: raw.url ? String(raw.url) : undefined,
    track: type === 'track' ? mapTrack({ id: raw.id, title: name, url: raw.url, coverid: raw.coverid ?? undefined,
      duration, type: raw.ct, tracknum: index + 1 }, index, t) : undefined
  };
}

/** seconds of a time as the server writes it: m:ss, h:mm:ss; none for an empty text */
function clockSeconds(value: string | undefined): number | undefined {
  if (!value) return undefined;
  const parts = value.split(':').map(Number);
  if (parts.some(Number.isNaN)) return undefined;
  return parts.reduce((seconds, part) => seconds * 60 + part, 0);
}

/** an alarm: its time of day as HH:MM, the days 0 (Sunday) … 6 */
export function mapAlarm(raw: RawAlarm, t: Texts): AlarmEntry {
  const sec = num(raw.time, 25200);
  const h = Math.floor((sec % 86400) / 3600);
  const m = Math.floor((sec % 3600) / 60);
  const dow = String(raw.dow ?? '');
  const url = String(raw.url ?? 'CURRENT_PLAYLIST');
  const shuffle = num(raw.shufflemode, 0);
  const shuffleMode: 0 | 1 | 2 = shuffle === 1 || shuffle === 2 ? shuffle : 0;
  return {
    id: String(raw.id),
    time: `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`,
    timeSeconds: sec,
    days: dow ? dow.split(',').map(x => Number(x.trim())).filter(n => !Number.isNaN(n)) : [],
    enabled: flag(raw.enabled),
    repeat: raw.repeat === undefined ? true : flag(raw.repeat),
    shuffleMode,
    volume: num(raw.volume, 45),
    url,
    soundName: url === 'CURRENT_PLAYLIST' ? t('msg.current-playlist') : url
  };
}

/** the sounds of alarm playlists grouped by their kind, in the order of the server; no url is the current playlist */
export function mapAlarmSounds(raw: RawAlarmSound[]): AlarmSoundGroup[] {
  const groups: AlarmSoundGroup[] = [];
  for (const item of raw) {
    const name = String(item.category ?? '');
    let group = groups.find(g => g.name === name);
    if (!group) groups.push((group = { name, sounds: [] }));
    group.sounds.push({ title: String(item.title ?? item.url ?? ''), value: item.url ? String(item.url) : 'CURRENT_PLAYLIST' });
  }
  return groups;
}

/** a favorite: a folder, a stream (any address with a protocol but a file) or a saved item */
export function mapFavorite(raw: RawFeedItem, index: number, t: Texts): FavoriteStation {
  const url = String(raw.url ?? '');
  const isFolder = flag(raw.hasitems) && !flag(raw.isaudio);
  const isRadio = /^[a-z][a-z0-9+.-]*:\/\//i.test(url) && !url.startsWith('file://');
  const image = raw.image ? String(raw.image) : '';
  return {
    // the id without the session prefix of the XMLBrowser
    id: String(raw.id ?? index).replace(/^[a-f0-9]{8}\./i, ''),
    title: String(raw.name ?? raw.title ?? t('msg.favorite-n', { p0: index + 1 })),
    subtitle: isFolder ? t('msg.favorite-folder') : isRadio ? t('msg.favorite-stream')
      : url.startsWith('db:') ? t('msg.favorite-library') : t('msg.favorite-saved'),
    type: isFolder ? 'folder' : isRadio ? 'radio' : 'playlist',
    url,
    // an icon of the server is a path, a station's icon an address of its own; a folder shows the folder symbol
    // (the server sends the general picture of the favorites for it)
    iconUrl: !image || isFolder ? undefined : /^https?:\/\//.test(image) ? image : `/${image.replace(/^\//, '')}`,
    hasItems: isFolder
  };
}

/** an entry of a plugin menu (<tag> items, the plain form) */
export function mapFeedEntry(raw: RawFeedItem): MenuEntry {
  return {
    id: String(raw.id),
    name: String(raw.name ?? ''),
    type: String(raw.type ?? (flag(raw.hasitems) ? 'link' : 'text')),
    // an opened stream has its icon as icon, a list entry as image
    image: raw.image ? String(raw.image) : raw.icon ? String(raw.icon) : undefined,
    url: raw.url ? String(raw.url) : undefined,
    isaudio: flag(raw.isaudio),
    hasitems: flag(raw.hasitems),
    line2: raw.line2 ? String(raw.line2) : undefined,
    bitrate: raw.bitrate ? num(raw.bitrate) : undefined,
    description: raw.description ? String(raw.description) : undefined,
    genre: raw.genre ? String(raw.genre) : undefined,
    homepage: raw.homepage ? String(raw.homepage) : undefined
  };
}

export function mapPlugin(raw: RawPlugin): PluginInfo {
  return {
    id: String(raw.id),
    name: String(raw.name ?? raw.id),
    description: String(raw.description ?? ''),
    icon: raw.icon ? String(raw.icon) : undefined,
    enabled: flag(raw.enabled),
    active: flag(raw.active),
    settings: Array.isArray(raw.settings) ? raw.settings : [],
    menus: Array.isArray(raw.menus) ? raw.menus : []
  };
}

export function mapSettingAnswer(raw: RawSettingAnswer | null | undefined): SettingAnswer {
  return {
    ok: flag(raw?.ok),
    message: raw?.message,
    error: raw?.error,
    fieldErrors: raw?.field_errors ?? {}
  };
}

/** the state of a scan: running, the per cent of its last step (-1: no total yet), the name of the step */
export function readScanProgress(raw: RawRescanProgress | null | undefined): { running: boolean; percent: number; step: string } {
  if (!raw || num(raw.rescan) !== 1) return { running: false, percent: 100, step: '' };
  const steps = String(raw.steps ?? '').split(',').filter(Boolean);
  const last = steps[steps.length - 1];
  const value = last ? raw[last] : undefined;
  return {
    running: true,
    percent: value !== undefined ? num(value as LmsNumber, -1) : -1,
    step: String(raw.fullname ?? raw.info ?? '')
  };
}

/**
 * The URL of an album or artist of the library as a favorite, as the LMS makes it (Perl: Slim::Plugin::Favorites
 * _objectInfoHandler; Java: LibraryFavorite.url): db:album.title=<title>, db:contributor.name=<name>, the name escaped
 * as uri_escape_utf8 does — encodeURIComponent escapes the same bytes (all but A–Z a–z 0–9 - _ . ! ~ * ' ( )). The same
 * URL as other clients save: an album saved on a Radio shows its heart filled here.
 */
export function libraryFavoriteUrl(kind: 'album' | 'artist', name: string): string {
  return (kind === 'album' ? 'db:album.title=' : 'db:contributor.name=') + encodeURIComponent(name);
}
