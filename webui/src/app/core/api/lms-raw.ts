/**
 * The answers of the server as they come (JSON-RPC/Cometd, the LMS format). A number may come as a number or as its
 * text (the LMS answers what Perl had: often strings), so the fields say so; the mappers (lms-mappers.ts) turn them
 * into the models of the WebUI. Only the fields the WebUI reads.
 */

/** a number as the LMS sends it: 12 or "12" */
export type LmsNumber = number | string;
/** a flag as the LMS sends it: 1, "1", 0, "0" (sometimes true/false) */
export type LmsFlag = number | string | boolean;

/** a song (titles_loop, playlist_loop, playlisttracks_loop with the tags of TRACK_TAGS) */
export interface RawTrack {
  id?: LmsNumber;
  title?: string;
  remote_title?: string;
  artist?: string;
  artist_id?: LmsNumber;
  artist_ids?: LmsNumber;
  albumartist?: string;
  album?: string;
  album_id?: LmsNumber;
  duration?: LmsNumber;
  tracknum?: LmsNumber;
  disc?: LmsNumber;
  disccount?: LmsNumber;
  year?: LmsNumber;
  genre?: string;
  composer?: string;
  composer_ids?: LmsNumber;
  conductor?: string;
  conductor_ids?: LmsNumber;
  band?: string;
  band_ids?: LmsNumber;
  type?: string;
  bitrate?: LmsNumber;
  samplerate?: LmsNumber;
  samplesize?: LmsNumber;
  filesize?: LmsNumber;
  url?: string;
  replay_gain?: LmsNumber;
  album_replay_gain?: LmsNumber;
  comment?: string;
  comments?: string;
  coverid?: string;
  artwork_track_id?: LmsNumber;
  artwork_url?: string;
}

/** an album (albums_loop) */
export interface RawAlbum {
  id?: LmsNumber;
  album?: string;
  title?: string;
  textkey?: string;
  artist?: string;
  artist_id?: LmsNumber;
  artists?: string;
  artist_ids?: LmsNumber;
  year?: LmsNumber;
  compilation?: LmsFlag;
  artwork_track_id?: LmsNumber;
}

/** an artist (artists_loop) */
export interface RawArtist {
  id?: LmsNumber;
  artist?: string;
  textkey?: string;
}

/** a genre (genres_loop) */
export interface RawGenre {
  id?: LmsNumber;
  genre?: string;
  textkey?: string;
}

/** a saved playlist (playlists_loop) */
export interface RawPlaylist {
  id?: LmsNumber;
  playlist?: string;
  title?: string;
  url?: string;
  textkey?: string;
}

/** an entry of a music folder (musicfolder → folder_loop) */
/** an entry of a music folder (mediafolder … tags:cdsuot, folder_loop) */
export interface RawFolderEntry {
  id?: LmsNumber;
  filename?: string;
  title?: string;
  /** folder, track, playlist, unknown */
  type?: string;
  /** the content type of a file (tag o; Perl: Queries mediafolderQuery) */
  ct?: string;
  /** m:ss, minutes beyond an hour (Perl: Track duration); empty for a folder */
  duration?: string;
  textkey?: string;
  url?: string;
  coverid?: string | null;
}

/** an alarm (alarms_loop) */
export interface RawAlarm {
  id?: LmsNumber;
  time?: LmsNumber;
  dow?: string;
  enabled?: LmsFlag;
  repeat?: LmsFlag;
  shufflemode?: LmsNumber;
  volume?: LmsNumber;
  url?: string;
}

/** an item of an XMLBrowser feed in the plain form: favorites items, <tag> items (loop_loop) */
export interface RawFeedItem {
  id?: LmsNumber;
  name?: string;
  title?: string;
  type?: string;
  image?: string;
  icon?: string;
  url?: string;
  isaudio?: LmsFlag;
  hasitems?: LmsFlag;
  line2?: string;
  bitrate?: LmsNumber;
  description?: string;
  genre?: string;
  homepage?: string;
}

/** a plugin (plugins_loop) */
export interface RawPlugin {
  id?: string;
  name?: string;
  description?: string;
  icon?: string;
  enabled?: LmsFlag;
  active?: LmsFlag;
  settings?: Array<{ id: string; scope: 'server' | 'player' }>;
  menus?: Array<{ tag: string; title: string; node: string; icon: string; weight: number }>;
}

/** the answer to a change of a setting (settings set, pluginsettings set) or to an action of a plugin */
export interface RawSettingAnswer {
  ok?: LmsFlag;
  message?: string;
  error?: string;
  field_errors?: Record<string, string>;
}

/** rescanprogress: rescan, the steps by name, each with its per cent (-1: no total yet) */
export interface RawRescanProgress {
  rescan?: LmsNumber;
  steps?: string;
  fullname?: string;
  info?: string;
  [step: string]: LmsNumber | string | undefined;
}

/** the loops of the library queries */
export interface AlbumsAnswer { albums_loop?: RawAlbum[]; count?: LmsNumber }
export interface ArtistsAnswer { artists_loop?: RawArtist[]; count?: LmsNumber }
export interface GenresAnswer { genres_loop?: RawGenre[]; count?: LmsNumber }
export interface PlaylistsAnswer { playlists_loop?: RawPlaylist[]; count?: LmsNumber }
export interface TitlesAnswer { titles_loop?: RawTrack[]; count?: LmsNumber }
/** __playlistTitle: the name of the playlist, missing when the server has none with the id */
export interface PlaylistTracksAnswer { playlisttracks_loop?: RawTrack[]; count?: LmsNumber; __playlistTitle?: string }
export interface FolderAnswer { folder_loop?: RawFolderEntry[]; count?: LmsNumber }
export interface AlarmsAnswer { alarms_loop?: RawAlarm[] }
/** a sound an alarm can play (alarm playlists, item_loop): its kind, title and url (none: the current playlist) */
export interface RawAlarmSound {
  category?: string;
  title?: string;
  url?: string | null;
  singleton?: LmsFlag;
}
export interface AlarmSoundsAnswer { item_loop?: RawAlarmSound[] }
export interface FeedAnswer { loop_loop?: RawFeedItem[]; title?: string; count?: LmsNumber }
/** plugins: the plugins and whether restartserver can start the server anew (1) */
export interface PluginsAnswer { plugins_loop?: RawPlugin[]; can_restart?: number }

/** randomplayisactive: the kind of the mix that goes on (track, album, contributor, year), "" without one */
export interface RandomMixActiveAnswer { _randomplayisactive?: string }

/** randomplaygenrelist: select all, select none, then each genre with its checkbox (1: the mixes take it) */
export interface RandomMixGenresAnswer { item_loop?: { text?: string; checkbox?: LmsNumber }[]; count?: LmsNumber }

/** a player in the state of the server (serverstatus players_loop) */
export interface RawServerPlayer {
  playerid: string;
  name: string;
  model: string;
  modelname: string;
  ip: string;
  isplaying: number;
  power: number;
  connected: number;
}

/** serverstatus: the totals of the library, the scan, the players (pushed over Cometd as well) */
export interface ServerStatusAnswer {
  'info total albums': number;
  'info total artists': number;
  'info total songs': number;
  rescan?: number;
  /** the end of the last scan (seconds); changes when a scan is done, whoever started it */
  lastscan?: string | number;
  /** while a scan has no total: what it has found so far */
  progressdone?: number;
  players_loop?: RawServerPlayer[];
}

/** status of a player: its state and (status - 1, the push) the playing song, or a page of its queue */
export interface PlayerStatusAnswer {
  player_name?: string;
  player_connected?: number;
  player_ip?: string;
  power?: number;
  mode?: 'play' | 'pause' | 'stop';
  time?: LmsNumber;
  duration?: LmsNumber;
  /** the volume, negative while muted */
  'mixer volume'?: LmsNumber;
  'playlist repeat'?: 0 | 1 | 2;
  'playlist shuffle'?: 0 | 1 | 2;
  playlist_cur_index?: LmsNumber;
  playlist_tracks?: LmsNumber;
  /** changes with the queue: a new value loads it anew */
  playlist_timestamp?: LmsNumber;
  will_sleep_in?: LmsNumber;
  playlist_loop?: RawTrack[];
}
