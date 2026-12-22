import { Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { AlarmSoundsAnswer, AlarmsAnswer } from '../api/lms-raw';
import { mapAlarm, mapAlarmSounds } from '../api/lms-mappers';
import { I18nService } from '../i18n/i18n.service';
import { LmsApiService } from '../api/lms-api.service';
import { AlarmEntry, AlarmSoundGroup } from '../models/lms.models';
import { ToastService } from '../toast.service';
import { PlayerStore } from './player.store';
import { SettingsForm } from '../models/settings-schema';
import { errorsAfter, sendSetting } from './setting-changes';
import { Latest } from './latest';

/**
 * The alarms of the active player (alarms 0 100 filter:all, alarm add|update|delete) and the settings of all of them,
 * drawn from the server's description (`settings schema|get|set alarms`)
 */
@Injectable({ providedIn: 'root' })
export class AlarmsStore {
  private i18n = inject(I18nService);
  private api = inject(LmsApiService);
  private player = inject(PlayerStore);
  private toast = inject(ToastService);

  readonly alarms = signal<AlarmEntry[]>([]);
  /** what an alarm can play (alarm playlists): current playlist, favorites, saved playlists … */
  readonly sounds = signal<AlarmSoundGroup[]>([]);
  /** the description of the settings of all alarms of the player — what it offers —, null until loaded */
  readonly settingsForm = signal<SettingsForm | null>(null);
  readonly settingsValues = signal<Record<string, unknown>>({});
  /** the errors of the last change of a setting, by its key */
  readonly settingsErrors = signal<Record<string, string>>({});
  /** all alarms of the player are off: none of them sounds */
  readonly allOff = computed<boolean>(() => this.settingsValues()['enabled'] === false);
  /** loaded once a view showed them: from then on they follow the active player */
  private shown = false;
  /** the newest question of each kind, for the player it names: a late answer, also for another player, is dropped */
  private readonly latest = new Latest<'alarms' | 'sounds' | 'form' | 'values'>();

  constructor() {
    effect(() => {
      const pid = this.player.activePlayerKey();
      // only the player is tracked
      untracked(() => {
        if (this.shown) this.load(pid);
      });
    });
  }

  show(): void {
    this.shown = true;
    this.load(this.player.activePlayer().playerid);
  }

  load(playerId = this.player.activePlayer().playerid): void {
    if (!playerId) {
      this.latest.drop();
      this.alarms.set([]);
      this.sounds.set([]);
      this.settingsForm.set(null);
      this.settingsValues.set({});
      return;
    }
    this.latest.ask('alarms', this.api.request<AlarmsAnswer>(playerId, ['alarms', 0, 100, 'filter:all'])).subscribe({
      next: res => this.alarms.set((res?.alarms_loop ?? []).map(raw => mapAlarm(raw, (k, p) => this.i18n.t(k, p)))),
      error: () => {}
    });
    this.loadSettings(playerId);
    this.latest.ask('sounds', this.api.request<AlarmSoundsAnswer>(playerId, ['alarm', 'playlists', 0, 9999])).subscribe({
      next: res => this.sounds.set(mapAlarmSounds(res?.item_loop ?? [])),
      error: () => {}
    });
  }

  /** the name of what the alarm plays: its title among the sounds, else its address */
  soundTitle(alarm: AlarmEntry): string {
    for (const group of this.sounds()) {
      const sound = group.sounds.find(s => s.value === alarm.url);
      if (sound) return sound.title;
    }
    return alarm.soundName;
  }

  /** whether the alarm plays something that is no longer among the sounds (a deleted favorite …) */
  isUnknownSound(alarm: AlarmEntry): boolean {
    return this.sounds().length > 0 && !this.sounds().some(g => g.sounds.some(s => s.value === alarm.url));
  }

  /** the settings of all alarms of the player as the server offers them, then their values */
  private loadSettings(playerId: string): void {
    this.latest.ask('form', this.api.request<SettingsForm>(playerId, ['settings', 'schema', 'alarms'])).subscribe({
      next: form => this.settingsForm.set(form ?? null),
      error: () => this.settingsForm.set(null)
    });
    this.loadSettingValues(playerId);
  }

  private loadSettingValues(playerId: string): void {
    const values = this.api.request<{ values?: Record<string, unknown> }>(playerId, ['settings', 'get', 'alarms']);
    this.latest.ask('values', values).subscribe({
      next: res => this.settingsValues.set(res?.values ?? {}),
      error: () => {}
    });
  }

  /**
   * Writes a setting of all alarms as the server takes it; its error stands at the field. The values are read back
   * either way, so the field shows what the server keeps.
   */
  async setSetting(key: string, value: string): Promise<void> {
    const pid = this.player.activePlayer().playerid;
    if (!pid) return;
    const answer = await sendSetting(this.api, this.i18n, pid, 'alarms', key, value);
    this.settingsErrors.update(errors => errorsAfter(errors, key, answer));
    if (answer.ok) this.toast.show(this.i18n.t('msg.alarm-settings-saved'));
    // the default volume shows on the alarms without their own
    if (answer.ok && key === 'defaultVolume') this.load(pid);
    else this.loadSettingValues(pid);
  }

  updateAlarmVolume(alarm: AlarmEntry, volume: number): void {
    const pid = this.player.activePlayer().playerid;
    const v = Math.min(100, Math.max(0, Math.round(Number(volume) || 0)));
    if (!pid || v === alarm.volume) return;
    this.alarms.update(list => list.map(a => (a.id === alarm.id ? { ...a, volume: v } : a)));
    this.api.request(pid, ['alarm', 'update', `id:${alarm.id}`, `volume:${v}`]).subscribe(() => {
      this.load(pid);
      this.toast.show(this.i18n.t('msg.alarm-volume', { p0: v }));
    });
  }

  toggleRepeat(alarm: AlarmEntry): void {
    const pid = this.player.activePlayer().playerid;
    if (!pid) return;
    const repeat = !alarm.repeat;
    this.alarms.update(list => list.map(a => (a.id === alarm.id ? { ...a, repeat } : a)));
    this.api.request(pid, ['alarm', 'update', `id:${alarm.id}`, `repeat:${repeat ? 1 : 0}`]).subscribe(() => {
      this.load(pid);
      this.toast.show(this.i18n.t(repeat ? 'msg.alarm-repeat-on' : 'msg.alarm-repeat-off'));
    });
  }

  updateAlarmSound(alarm: AlarmEntry, value: string): void {
    const pid = this.player.activePlayer().playerid;
    if (!pid || value === alarm.url) return;
    // Perl: alarm update url:0 is the current playlist
    const url = value === 'CURRENT_PLAYLIST' ? '0' : value;
    this.alarms.update(list => list.map(a => (a.id === alarm.id ? { ...a, url: value } : a)));
    this.api.request(pid, ['alarm', 'update', `id:${alarm.id}`, `url:${url}`]).subscribe(() => {
      this.load(pid);
      this.toast.show(this.i18n.t('msg.alarm-sound', { p0: this.soundTitle({ ...alarm, url: value }) }));
    });
  }

  updateAlarmShuffle(alarm: AlarmEntry, mode: number): void {
    const pid = this.player.activePlayer().playerid;
    const shuffleMode: 0 | 1 | 2 = mode === 1 || mode === 2 ? mode : 0;
    if (!pid || shuffleMode === alarm.shuffleMode) return;
    this.alarms.update(list => list.map(a => (a.id === alarm.id ? { ...a, shuffleMode } : a)));
    this.api.request(pid, ['alarm', 'update', `id:${alarm.id}`, `shufflemode:${shuffleMode}`]).subscribe(() => {
      this.load(pid);
      const keys = ['msg.shuffle-off', 'msg.shuffle-tracks', 'msg.shuffle-albums'] as const;
      this.toast.show(this.i18n.t(keys[shuffleMode]));
    });
  }

  toggleAlarm(alarm: AlarmEntry): void {
    const pid = this.player.activePlayer().playerid;
    if (!pid) return;
    const enabled = !alarm.enabled;
    this.alarms.update(list => list.map(a => (a.id === alarm.id ? { ...a, enabled } : a)));
    this.api.request(pid, ['alarm', 'update', `id:${alarm.id}`, `enabled:${enabled ? 1 : 0}`]).subscribe(() => {
      this.load(pid);
      this.toast.show(this.i18n.t(enabled ? 'msg.alarm-on' : 'msg.alarm-off'));
    });
  }

  updateAlarmTime(alarm: AlarmEntry, hhmm: string): void {
    const pid = this.player.activePlayer().playerid;
    if (!pid || !hhmm.includes(':')) return;
    const [h, m] = hhmm.split(':');
    const sec = (Number(h) || 0) * 3600 + (Number(m) || 0) * 60;
    this.api.request(pid, ['alarm', 'update', `id:${alarm.id}`, `time:${sec}`]).subscribe(() => {
      this.load(pid);
      this.toast.show(this.i18n.t('msg.alarm-time', { p0: hhmm }));
    });
  }

  toggleAlarmDay(alarm: AlarmEntry, day: number): void {
    const pid = this.player.activePlayer().playerid;
    if (!pid) return;
    const param = alarm.days.includes(day) ? `dowDel:${day}` : `dowAdd:${day}`;
    this.api.request(pid, ['alarm', 'update', `id:${alarm.id}`, param]).subscribe(() => this.load(pid));
  }

  addLiveAlarm(): void {
    const pid = this.player.activePlayer().playerid;
    if (!pid) {
      this.toast.show(this.i18n.t('msg.connect-player-first'));
      return;
    }
    this.api.request(pid, ['alarm', 'add', 'time:25200', 'dow:1,2,3,4,5', 'enabled:1']).subscribe(() => {
      this.load(pid);
      this.toast.show(this.i18n.t('msg.alarm-created'));
    });
  }

  deleteAlarm(alarm: AlarmEntry): void {
    const pid = this.player.activePlayer().playerid;
    if (!pid) return;
    this.api.request(pid, ['alarm', 'delete', `id:${alarm.id}`]).subscribe(() => {
      this.load(pid);
      this.toast.show(this.i18n.t('msg.alarm-deleted'));
    });
  }
}
