export interface PlayerInfo {
  playerid: string;
  name: string;
  modelname: string;
  model: string;
  ip: string;
  power: number;
  connected: number;
  isplaying: number;
  mode: 'play' | 'pause' | 'stop';
  volume: number;
  muted: boolean;
  repeat: 0 | 1 | 2;
  shuffle: 0 | 1 | 2;
  sleepRemaining: number;
  currentTrackIndex: number;
  elapsed: number;
  duration: number;
}

export const EMPTY_PLAYER: PlayerInfo = {
  playerid: '',
  name: '',
  modelname: '',
  model: 'none',
  ip: '—',
  power: 0,
  connected: 0,
  isplaying: 0,
  mode: 'stop',
  volume: 0,
  muted: false,
  repeat: 0,
  shuffle: 0,
  sleepRemaining: 0,
  currentTrackIndex: 0,
  elapsed: 0,
  duration: 0
};

export interface ContributorRef {
  id: number;
  name: string;
}

export interface TrackItem {
  id: number;
  title: string;
  artist: string;
  album: string;
  albumId: number;
  duration: number;
  tracknum?: number;
  disc?: number;
  disccount?: number;
  year?: number;
  genre?: string;
  // Classical & Role-specific Contributors (from Tag 'A'/'S': composer, conductor, band, albumartist)
  artists?: ContributorRef[];
  composer?: string;
  composers?: ContributorRef[];
  conductor?: string;
  conductors?: ContributorRef[];
  band?: string;
  bands?: ContributorRef[];
  albumArtist?: string;
  coverUrl?: string;
  // Technical details from core.format / TrackTags (o, r, T, I, f, u, Y, X, k)
  contentType?: string;     // Tag 'o': e.g. 'flc', 'mp3', 'aac'
  bitrate?: string;         // Tag 'r': e.g. '924 kbps VBR' or '320 kbps CBR'
  sampleRate?: number;      // Tag 'T': e.g. 44100, 96000
  sampleSize?: number;      // Tag 'I': e.g. 16, 24
  fileSize?: number;        // Tag 'f': bytes
  url?: string;             // Tag 'u': file:///...
  trackReplayGain?: string; // Tag 'Y': e.g. '-6.42 dB'
  albumReplayGain?: string; // Tag 'X': e.g. '-5.80 dB'
  comment?: string;         // Tag 'k'
}

export interface AlbumItem {
  id: number;
  title: string;
  textkey: string; // Dynamic first character (0-9, A-Z, etc.) from server indexList
  artist: string;
  artistId?: number;
  artists?: ContributorRef[];
  year: number;
  genre: string;
  compilation?: boolean;
  coverUrl?: string;
  tracks: TrackItem[];
}

export interface ArtistItem {
  id: number;
  name: string;
  textkey: string; // Dynamic first character (e.g. '3' for '30 Seconds to Mars', 'B' for 'Beatles')
}

export interface GenreItem {
  id: number;
  name: string;
  textkey: string;
}

export interface PlaylistItem {
  id: number;
  title: string;
  url?: string;
  textkey: string;
}

export interface FavoriteStation {
  id: string; // Hierarchical item_id from server (e.g. '0', '1', '2.0')
  title: string;
  subtitle: string;
  type: 'radio' | 'playlist' | 'folder';
  url: string;
  iconUrl?: string;
  hasItems?: boolean;
}

/** an entry of a music folder: a folder, a playlist or a song (as a track) */
export interface FolderEntry {
  id: string;
  name: string;
  type: 'folder' | 'track' | 'playlist' | 'unknown';
  meta?: string;
  duration?: number;
  url?: string;
  track?: TrackItem;
}

export interface AlarmEntry {
  id: string;
  time: string;        // Formatted HH:MM
  timeSeconds: number; // Seconds since midnight
  days: number[];      // 0=Sun .. 6=Sat
  enabled: boolean;
  repeat: boolean;
  shuffleMode: 0 | 1 | 2;
  volume: number;
  url: string;
  soundName: string;
}

/** A kind of alarm sounds (current playlist, favorites, playlists …) with its sounds; value CURRENT_PLAYLIST is none */
export interface AlarmSoundGroup {
  name: string;
  sounds: Array<{ title: string; value: string }>;
}

/** A plugin of the server (`plugins`) */
export interface PluginInfo {
  id: string;
  name: string;
  /** HTML from the LMS strings (links) — shown sanitized */
  description: string;
  icon?: string;
  /** on in the settings */
  enabled: boolean;
  /** loaded at this start; enabled ≠ active: a restart is pending */
  active: boolean;
  settings: Array<{ id: string; scope: 'server' | 'player' }>;
  /** its menus: the word of their commands, title, node, icon */
  menus: PluginMenu[];
}

/** The menu of a plugin, e.g. a radio directory (`plugins` → menus; Perl: OPMLBased) */
export interface PluginMenu {
  tag: string;
  title: string;
  node: string;
  icon: string;
  weight: number;
}

/** An entry of a plugin menu as the LMS answers `<tag> items` for clients other than Jive */
export interface MenuEntry {
  id: string;
  name: string;
  /** link (a folder), search, audio, text */
  type: string;
  image?: string;
  url?: string;
  isaudio: boolean;
  hasitems: boolean;
  /** a stream: its second line (format, bitrate, country …) and bitrate in kbps */
  line2?: string;
  bitrate?: number;
  /** the details of an opened stream (LMS: the attributes of an audio item) */
  description?: string;
  genre?: string;
  homepage?: string;
}
