import { Injectable, computed, inject, signal } from '@angular/core';
import { PlayerStatusAnswer, ServerStatusAnswer } from '../api/lms-raw';
import { I18nService } from '../i18n/i18n.service';
import { firstValueFrom } from 'rxjs';
import { CometdService } from '../cometd.service';
import { LmsApiService } from '../api/lms-api.service';
import { EMPTY_PLAYER, PlayerInfo, TrackItem } from '../models/lms.models';
import { ToastService } from '../toast.service';

const ACTIVE_PLAYER_STORAGE_KEY = 'jslimserver_active_player_id';
const TRACK_TAGS = 'tags:acdefgHijIkKlnopqrStTuwyYX';
/** the queue is loaded in pages of this size */
const QUEUE_PAGE = 500;

/**
 * The players, the active one, their state and their queues.
 * <p>
 * Live state over Cometd: `serverstatus` and, per player, `status - 1` — the status and the playing song. The queue is
 * loaded over JSON-RPC in pages only when its `playlist_timestamp` changes, so a push does not carry the whole queue.
 * After a command no extra status is requested: the push follows. Commands update the state at once (optimistic), the
 * push corrects it.
 */
@Injectable({ providedIn: 'root' })
export class PlayerStore {
  private i18n = inject(I18nService);
  private api = inject(LmsApiService);
  private cometd = inject(CometdService);
  private toast = inject(ToastService);

  readonly serverStatus = signal<ServerStatusAnswer | null>(null);
  /** the end of the last scan, from the server's status (pushed over Cometd): a new value means the library changed */
  readonly lastScan = computed(() => this.serverStatus()?.lastscan ?? null);
  /** a scan runs (any: the WebUI's, the scheduled one, one of a player or the CLI) */
  readonly scanning = computed(() => Number(this.serverStatus()?.rescan ?? 0) === 1);
  readonly players = signal<PlayerInfo[]>([]);
  readonly activePlayerId = signal<string>(readStoredPlayer());
  readonly playerQueues = signal<Record<string, TrackItem[]>>({});
  /** the playing song of each player, from the push */
  readonly playingTracks = signal<Record<string, TrackItem | null>>({});

  private subscribedPlayers = new Set<string>();
  private queueTimestamps = new Map<string, number>();

  readonly activePlayer = computed<PlayerInfo>(() => {
    const list = this.players();
    const id = this.activePlayerId();
    return list.find(p => p.playerid === id) ?? list[0] ?? { ...EMPTY_PLAYER, name: this.i18n.t('msg.no-player'), modelname: this.i18n.t('msg.waiting-player') };
  });

  /** the id of the active player — changes only when another player becomes active (activePlayer changes every tick) */
  readonly activePlayerKey = computed<string>(() => this.activePlayer().playerid);

  readonly activeQueue = computed<TrackItem[]>(() => {
    const p = this.activePlayer();
    if (!p.playerid) return [];
    return this.playerQueues()[p.playerid] ?? [];
  });

  readonly currentTrack = computed<TrackItem | null>(() => {
    const p = this.activePlayer();
    if (!p.playerid) return null;
    return this.playingTracks()[p.playerid] ?? null;
  });

  readonly progressPercent = computed<number>(() => {
    const p = this.activePlayer();
    if (!p.duration) return 0;
    return Math.min(100, Math.max(0, (p.elapsed / p.duration) * 100));
  });

  constructor() {
    this.startElapsedTicker();
    this.connectLive();
  }

  /** the time of a playing song moves on between the pushes; it stops at the end until the next push */
  private startElapsedTicker(): void {
    setInterval(() => {
      if (!this.players().some(p => p.mode === 'play' && p.power)) return;
      this.players.update(list =>
        list.map(p => {
          if (p.mode !== 'play' || !p.power) return p;
          const next = p.elapsed + 1;
          return { ...p, elapsed: p.duration > 0 ? Math.min(next, p.duration) : next };
        })
      );
    }, 1000);
  }

  private connectLive(): void {
    this.cometd.connect(async () => {
      this.subscribedPlayers.clear();
      this.queueTimestamps.clear();
      await this.cometd.slimSubscribe<ServerStatusAnswer>(
        'serverstatus',
        '',
        // no playerprefs:/prefs: — with them every change of a player setting pushes the whole serverstatus
        // (Perl serverstatusQuery_filter; the tone settings live in the player settings)
        ['serverstatus', 0, 100],
        data => this.handleServerStatus(data)
      );
    });
  }

  private handleServerStatus(data: ServerStatusAnswer): void {
    if (!data) return;
    this.serverStatus.set(data);
      // Disconnected players stay in LMS serverstatus for 5 minutes (PlayerForgetting); hide them in the UI at once.
    const loop = (data.players_loop ?? []).filter(lp => Number(lp.connected ?? 1) !== 0);
    if (loop.length === 0) {
      this.players.set([]);
      this.dropStaleSubscriptions(new Set());
      return;
    }

    const existing = new Map(this.players().map(p => [p.playerid, p]));
    const updated: PlayerInfo[] = loop.map(lp => {
      const prev = existing.get(lp.playerid);
      return {
        playerid: lp.playerid,
        name: lp.name ?? prev?.name ?? 'Squeezebox',
        modelname: lp.modelname ?? prev?.modelname ?? 'Player',
        model: lp.model ?? prev?.model ?? 'squeezebox',
        ip: lp.ip ?? prev?.ip ?? '',
        power: lp.power ?? prev?.power ?? 1,
        connected: Number(lp.connected ?? 1),
        isplaying: lp.isplaying ?? prev?.isplaying ?? 0,
        mode: prev?.mode ?? (lp.isplaying ? 'play' : 'pause'),
        volume: prev?.volume ?? 50,
        muted: prev?.muted ?? false,
        repeat: prev?.repeat ?? 0,
        shuffle: prev?.shuffle ?? 0,
        sleepRemaining: prev?.sleepRemaining ?? 0,
        currentTrackIndex: prev?.currentTrackIndex ?? 0,
        elapsed: prev?.elapsed ?? 0,
        duration: prev?.duration ?? 0
      };
    });

    this.players.set(updated);
    const stored = readStoredPlayer();
    if (stored && updated.some(p => p.playerid === stored)) {
      this.activePlayerId.set(stored);
    } else if (!updated.some(p => p.playerid === this.activePlayerId())) {
      this.activePlayerId.set(updated[0].playerid);
    }
    this.dropStaleSubscriptions(new Set(updated.map(p => p.playerid)));
    this.ensurePlayerSubscriptions(updated);
  }

  private dropStaleSubscriptions(activeIds: Set<string>): void {
    for (const id of [...this.subscribedPlayers]) {
      if (activeIds.has(id)) continue;
      this.subscribedPlayers.delete(id);
      this.queueTimestamps.delete(id);
      void this.cometd.slimUnsubscribe(`playerstatus/${id.replace(/:/g, '')}`);
    }
  }

  private ensurePlayerSubscriptions(players: PlayerInfo[]): void {
    for (const p of players) {
      if (this.subscribedPlayers.has(p.playerid)) continue;
      this.subscribedPlayers.add(p.playerid);
      this.cometd.slimSubscribe<PlayerStatusAnswer>(
        `playerstatus/${p.playerid.replace(/:/g, '')}`,
        p.playerid,
        ['status', '-', 1, TRACK_TAGS],
        st => this.applyPlayerStatus(p.playerid, st)
      ).catch(() => this.subscribedPlayers.delete(p.playerid));      // the next serverstatus asks again
    }
  }

  private applyPlayerStatus(playerId: string, st: PlayerStatusAnswer): void {
    if (!st) return;

    if (st.player_connected !== undefined && Number(st.player_connected) === 0) {
      const remaining = this.players().filter(p => p.playerid !== playerId);
      this.players.set(remaining);
      if (remaining.length > 0 && !remaining.some(p => p.playerid === this.activePlayerId())) {
        this.activePlayerId.set(remaining[0].playerid);
      }
      this.dropStaleSubscriptions(new Set(remaining.map(p => p.playerid)));
      return;
    }

    this.players.update(list =>
      list.map(p => {
        if (p.playerid !== playerId) return p;
        const rawVol = st['mixer volume'] !== undefined ? Number(st['mixer volume']) : p.volume;
        const repeat = (Number(st['playlist repeat'] ?? p.repeat) as 0 | 1 | 2) || 0;
        const shuffle = (Number(st['playlist shuffle'] ?? p.shuffle) as 0 | 1 | 2) || 0;
        return {
          ...p,
          name: st.player_name ?? p.name,
          ip: st.player_ip ?? p.ip,
          power: st.power !== undefined ? Number(st.power) : p.power,
          connected: st.player_connected !== undefined ? Number(st.player_connected) : p.connected,
          mode: st.mode ?? p.mode,
          isplaying: st.mode === 'play' ? 1 : 0,
          volume: Math.abs(rawVol),
          muted: rawVol < 0,
          repeat,
          shuffle,
          sleepRemaining: st.will_sleep_in !== undefined ? Number(st.will_sleep_in) : 0,
          currentTrackIndex:
            st.playlist_cur_index !== undefined ? Number(st.playlist_cur_index) : 0,
          elapsed: st.time !== undefined ? Math.floor(Number(st.time)) : 0,
          duration: st.duration !== undefined ? Math.floor(Number(st.duration)) : 0
        };
      })
    );

    const tracks = Number(st.playlist_tracks ?? 0);
    const playing = tracks > 0 && Array.isArray(st.playlist_loop) && st.playlist_loop.length > 0
      ? this.api.mapRawTrack(st.playlist_loop[0], Number(st.playlist_cur_index ?? 0))
      : null;
    this.playingTracks.update(map => ({ ...map, [playerId]: playing }));

    if (tracks === 0) {
      this.queueTimestamps.delete(playerId);
      this.playerQueues.update(q => ({ ...q, [playerId]: [] }));
      return;
    }
    const timestamp = Number(st.playlist_timestamp ?? 0);
    if (this.queueTimestamps.get(playerId) !== timestamp) {
      this.queueTimestamps.set(playerId, timestamp);
      this.loadQueue(playerId, tracks);
    }
  }

  /** the whole queue in pages; a newer push that changes it again loads it again */
  private async loadQueue(playerId: string, tracks: number): Promise<void> {
    const timestamp = this.queueTimestamps.get(playerId);
    const queue: TrackItem[] = [];
    try {
      for (let start = 0; start < tracks; start += QUEUE_PAGE) {
        const page = await firstValueFrom(
          this.api.request<PlayerStatusAnswer>(playerId, ['status', start, QUEUE_PAGE, TRACK_TAGS])
        );
        if (this.queueTimestamps.get(playerId) !== timestamp) return;      // changed meanwhile
        (page?.playlist_loop ?? []).forEach((raw, i) => queue.push(this.api.mapRawTrack(raw, start + i)));
      }
      this.playerQueues.update(q => ({ ...q, [playerId]: queue }));
    } catch {
      this.queueTimestamps.delete(playerId);      // the next push tries again
    }
  }

  private send(playerId: string, command: (string | number)[]): void {
    this.api.request(playerId, command).subscribe({
      error: () => this.toast.show(this.i18n.t('msg.command-failed'))
    });
  }

  private updatePlayer(playerId: string, change: (p: PlayerInfo) => PlayerInfo): void {
    this.players.update(list => list.map(p => (p.playerid === playerId ? change(p) : p)));
  }

  selectPlayer(playerId: string): void {
    if (!playerId) return;
    this.activePlayerId.set(playerId);
    try {
      localStorage.setItem(ACTIVE_PLAYER_STORAGE_KEY, playerId);
    } catch {
      // without storage the choice lasts for this visit
    }
    const p = this.players().find(x => x.playerid === playerId);
    if (p) this.toast.show(this.i18n.t('msg.active-player', { p0: p.name }));
  }

  togglePlayPause(playerId = this.activePlayer().playerid): void {
    const target = this.players().find(p => p.playerid === playerId);
    if (!target) return;
    const nextMode: 'play' | 'pause' = target.mode === 'play' ? 'pause' : 'play';
    this.updatePlayer(playerId, p => ({ ...p, mode: nextMode, isplaying: nextMode === 'play' ? 1 : 0, power: 1 }));
    this.send(playerId, target.mode === 'play' ? ['pause', 1] : target.mode === 'pause' ? ['pause', 0] : ['play']);
  }

  togglePower(playerId: string): void {
    const target = this.players().find(p => p.playerid === playerId);
    if (!target) return;
    const nextPower = target.power === 1 ? 0 : 1;
    this.updatePlayer(playerId, p => ({
      ...p,
      power: nextPower,
      mode: nextPower ? p.mode : 'stop',
      isplaying: nextPower ? p.isplaying : 0
    }));
    this.send(playerId, ['power', nextPower]);
    this.toast.show(`${target.name}: ${this.i18n.t(nextPower ? 'msg.power-on' : 'msg.power-off')}`);
  }

  setVolume(playerId: string, volume: number): void {
    if (!playerId) return;
    const clamped = Math.max(0, Math.min(100, Number(volume)));
    this.updatePlayer(playerId, p => ({ ...p, volume: clamped, muted: clamped === 0 }));
    this.send(playerId, ['mixer', 'volume', clamped]);
  }

  toggleMute(): void {
    const p = this.activePlayer();
    if (!p.playerid) return;
    this.updatePlayer(p.playerid, item => ({ ...item, muted: !p.muted }));
    this.send(p.playerid, ['mixer', 'muting', p.muted ? 0 : 1]);
  }

  seekToSeconds(seconds: number): void {
    const p = this.activePlayer();
    if (!p.playerid) return;
    const newSec = Math.max(0, Math.floor(seconds));
    this.updatePlayer(p.playerid, item => ({ ...item, elapsed: newSec }));
    this.send(p.playerid, ['time', newSec]);
  }

  /** a position in the playing song as a share of its duration (0 … 1), e.g. a click on the progress bar */
  seekToRatio(ratio: number): void {
    this.seekToSeconds(Math.max(0, Math.min(1, ratio)) * this.activePlayer().duration);
  }

  nextTrack(): void {
    const p = this.activePlayer();
    if (p.playerid) this.send(p.playerid, ['playlist', 'index', '+1']);
  }

  prevTrack(): void {
    const p = this.activePlayer();
    if (p.playerid) this.send(p.playerid, ['playlist', 'index', '-1']);
  }

  cycleRepeat(): void {
    const p = this.activePlayer();
    const next = ((p.repeat + 1) % 3) as 0 | 1 | 2;
    if (!p.playerid) return;
    this.updatePlayer(p.playerid, item => ({ ...item, repeat: next }));
    this.send(p.playerid, ['playlist', 'repeat', next]);
    this.toast.show(this.i18n.t(['msg.repeat-off', 'msg.repeat-track', 'msg.repeat-queue'][next]));
  }

  cycleShuffle(): void {
    const p = this.activePlayer();
    const next = ((p.shuffle + 1) % 3) as 0 | 1 | 2;
    if (!p.playerid) return;
    this.updatePlayer(p.playerid, item => ({ ...item, shuffle: next }));
    this.send(p.playerid, ['playlist', 'shuffle', next]);
    this.toast.show(this.i18n.t(['msg.shuffle-off', 'msg.shuffle-tracks', 'msg.shuffle-albums'][next]));
  }

  setSleepTimer(minutes: number): void {
    const p = this.activePlayer();
    if (!p.playerid) return;
    const seconds = minutes * 60;
    this.updatePlayer(p.playerid, item => ({ ...item, sleepRemaining: seconds }));
    this.send(p.playerid, ['sleep', seconds]);
    this.toast.show(minutes > 0 ? this.i18n.t('msg.sleep-minutes', { p0: minutes }) : this.i18n.t('msg.sleep-off'));
  }

  // Queue

  jumpToQueueIndex(index: number): void {
    const p = this.activePlayer();
    if (!p.playerid) return;
    const track = this.activeQueue()[index] ?? null;
    this.updatePlayer(p.playerid, item => ({
      ...item, currentTrackIndex: index, elapsed: 0, mode: 'play', isplaying: 1, power: 1
    }));
    if (track) this.playingTracks.update(map => ({ ...map, [p.playerid]: track }));
    this.send(p.playerid, ['playlist', 'index', index]);
  }

  removeFromQueue(index: number): void {
    const p = this.activePlayer();
    if (!p.playerid) return;
    this.playerQueues.update(q => {
      const list = [...(q[p.playerid] ?? [])];
      list.splice(index, 1);
      return { ...q, [p.playerid]: list };
    });
    this.send(p.playerid, ['playlist', 'delete', index]);
  }

  moveQueueItem(fromIndex: number, toIndex: number): void {
    const p = this.activePlayer();
    if (!p.playerid) return;
    const current = this.playerQueues()[p.playerid] ?? [];
    if (toIndex < 0 || toIndex >= current.length || fromIndex === toIndex) return;
    this.playerQueues.update(q => {
      const list = [...(q[p.playerid] ?? [])];
      const [moved] = list.splice(fromIndex, 1);
      list.splice(toIndex, 0, moved);
      return { ...q, [p.playerid]: list };
    });
    this.send(p.playerid, ['playlist', 'move', fromIndex, toIndex]);
  }

  clearQueue(): void {
    const p = this.activePlayer();
    if (!p.playerid) return;
    this.playerQueues.update(q => ({ ...q, [p.playerid]: [] }));
    this.playingTracks.update(map => ({ ...map, [p.playerid]: null }));
    this.updatePlayer(p.playerid, item => ({ ...item, mode: 'stop', isplaying: 0, elapsed: 0 }));
    this.send(p.playerid, ['playlist', 'clear']);
    this.toast.show(this.i18n.t('msg.queue-cleared'));
  }

  saveQueueAsPlaylist(title: string, onDone?: () => void): void {
    const p = this.activePlayer();
    if (!p.playerid || !title.trim()) return;
    this.api.request(p.playerid, ['playlist', 'save', title.trim()]).subscribe({
      next: () => onDone?.(),
      error: () => this.toast.show(this.i18n.t('msg.playlist-not-saved'))
    });
  }

  /** playlistcontrol cmd:load|insert|add with the filters of the library */
  playlistControl(mode: 'load' | 'insert' | 'add', ...filterParams: string[]): void {
    const p = this.activePlayer();
    if (!p.playerid) {
      this.toast.show(this.i18n.t('msg.no-active-player'));
      return;
    }
    this.send(p.playerid, ['playlistcontrol', `cmd:${mode}`, ...filterParams]);
  }

  /** a URL (a file, a playlist file, a stream) played, added at the end or next (Perl: playlistXitemCommand) */
  playUrl(url: string, title?: string, mode: 'load' | 'insert' | 'add' = 'load'): void {
    const p = this.activePlayer();
    if (!p.playerid) return;
    const cmd: (string | number)[] = ['playlist', mode === 'load' ? 'play' : mode, url];
    if (title) cmd.push(title);
    this.send(p.playerid, cmd);
  }
}

function readStoredPlayer(): string {
  try {
    return localStorage.getItem(ACTIVE_PLAYER_STORAGE_KEY) || '';
  } catch {
    return '';
  }
}
