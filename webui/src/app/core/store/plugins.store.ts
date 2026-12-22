import { Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { FeedAnswer, PluginsAnswer } from '../api/lms-raw';
import { mapFeedEntry, mapPlugin } from '../api/lms-mappers';
import { I18nService } from '../i18n/i18n.service';
import { firstValueFrom } from 'rxjs';
import { LmsApiService } from '../api/lms-api.service';
import { ServerHealth } from '../api/server-health.service';
import { ToastService } from '../toast.service';
import { PlayerStore } from './player.store';
import { Latest } from './latest';
import { SchemaField, SettingAnswer } from '../models/settings-schema';
import { MenuEntry, PluginInfo, PluginMenu } from '../models/lms.models';
import { errorsAfter, errorsOf, sendChange } from './setting-changes';

/** A level of a plugin menu */
export interface MenuLevel {
  title: string;
  entries: MenuEntry[];
  count: number;
}

export interface SchemaArea {
  id: string;
  scope: 'server' | 'player';
  title: string;
  fields: SchemaField[];
}

export interface SchemaAction {
  name: string;
  title: string;
  scope: 'server' | 'player';
  params: SchemaField[];
}

export interface PluginSchema {
  id: string;
  active: number;
  areas: SchemaArea[];
  actions: SchemaAction[];
}

/** the values of a settings area as the server sends them (a secret only as {set: 1|0}) */
type Values = Record<string, unknown>;

/**
 * The plugins in the WebUI without knowing any of them: the list, switching them
 * on and off, the description of their settings and actions, their values (server-wide and of the active player),
 * changing a value and running an action. Secrets never reach the client: the server sends only `{set: 1|0}`.
 */
@Injectable({ providedIn: 'root' })
export class PluginsStore {
  private i18n = inject(I18nService);
  private api = inject(LmsApiService);
  private player = inject(PlayerStore);
  private toast = inject(ToastService);
  private health = inject(ServerHealth);

  readonly plugins = signal<PluginInfo[]>([]);
  /** the server can start itself anew (`restartserver`), so a switched plugin can take effect at once */
  readonly canRestart = signal(false);
  readonly selectedId = signal<string | null>(null);
  readonly schema = signal<PluginSchema | null>(null);
  readonly values = signal<{ server?: Values; player?: Values }>({});
  /** errors per scope and key: "server.ignoreArtists" */
  readonly fieldErrors = signal<Record<string, string>>({});
  /** the newest schema and values, for the plugin and player they name: those of another one are dropped */
  private readonly latest = new Latest<'schema' | 'values'>();

  /**
   * the menus of the loaded plugins on the home menu, by weight — the navigation shows them (a plugin's setting of a
   * player, node player_settings, is in its settings form)
   */
  readonly menus = computed<PluginMenu[]>(() =>
    this.plugins()
      .filter(p => p.active)
      .flatMap(p => p.menus)
      .filter(m => m.node === 'home')
      .sort((a, b) => a.weight - b.weight)
  );

  constructor() {
    // the store keeps its list itself: once at the start, again after switching one on or off and after the
    // server was gone — no view loads it
    this.load();
    let wasOffline = false;
    effect(() => {
      const offline = this.health.offline();
      untracked(() => {
        if (wasOffline && !offline) this.load();
        wasOffline = offline;
      });
    });
    // the player's values follow the active player
    effect(() => {
      this.player.activePlayerKey();
      untracked(() => {
        const id = this.selectedId();
        if (id) this.loadValues(id);
      });
    });
  }

  private load(): void {
    this.api.request<PluginsAnswer>('', ['plugins', 0, 100]).subscribe({
      next: res => {
        this.plugins.set((res?.plugins_loop ?? []).map(mapPlugin));
        this.canRestart.set(Number(res?.can_restart) === 1);
      },
      error: () => this.toast.show(this.i18n.t('msg.plugins-not-loaded'))
    });
  }

  /**
   * Starts the server anew so that the switched plugins take effect; the list loads again when the server is back
   * (see the constructor)
   */
  restartServer(): void {
    this.api.request('', ['restartserver']).subscribe({
      next: () => this.toast.show(this.i18n.t('msg.server-restarting')),
      error: () => this.toast.show(this.i18n.t('msg.server-not-restarted'))
    });
  }

  select(id: string | null): void {
    this.selectedId.set(id);
    this.schema.set(null);
    this.values.set({});
    this.fieldErrors.set({});
    if (!id) {
      this.latest.drop();
      return;
    }
    this.latest.ask('schema', this.api.request<PluginSchema>('', ['pluginsettings', 'schema', id])).subscribe({
      next: schema => this.schema.set(schema),
      error: () => this.toast.show(this.i18n.t('msg.plugin-schema-missing'))
    });
    this.loadValues(id);
  }

  private loadValues(id: string): void {
    const pid = this.player.activePlayer().playerid;
    const values = this.api.request<{ server?: Values; player?: Values }>(pid, ['pluginsettings', 'get', id]);
    this.latest.ask('values', values).subscribe({
      next: answer => this.values.set(answer ?? {}),
      // a plugin that is off has no values: its form is not shown
      error: () => this.values.set({})
    });
  }

  setEnabled(plugin: PluginInfo, on: boolean): void {
    this.api.request('', ['pluginenable', plugin.id, on ? 1 : 0]).subscribe({
      next: () => {
        this.load();
        this.toast.show(this.i18n.t('msg.plugin-switched', { p0: plugin.name, p1: this.i18n.t(on ? 'msg.switched-on' : 'msg.switched-off') }));
      },
      error: () => this.toast.show(this.i18n.t('msg.not-changed'))
    });
  }

  /** a value of a client is a string: 1/0, a list as JSON array, "" for none */
  async setValue(scope: 'server' | 'player', key: string, value: string): Promise<void> {
    const id = this.selectedId();
    if (!id) return;
    const pid = scope === 'player' ? this.player.activePlayer().playerid : '';
    const cmd: (string | number)[] = ['pluginsettings', 'set', id, `${key}:${value}`];
    if (scope === 'player') cmd.push('scope:player');
    const answer = await sendChange(this.api, this.i18n, pid, cmd);
    this.fieldErrors.update(errors => errorsAfter(errors, key, answer, `${scope}.`));
    if (answer.ok) this.toast.show(this.i18n.t('msg.saved'));
    this.loadValues(id);
  }

  /** runs an action; the dialog shows the answer */
  async runAction(action: SchemaAction, params: Record<string, string>): Promise<SettingAnswer> {
    const id = this.selectedId();
    if (!id) return { ok: false, fieldErrors: {} };
    const pid = action.scope === 'player' ? this.player.activePlayer().playerid : '';
    const cmd: (string | number)[] = [id, action.name];
    Object.entries(params).forEach(([key, value]) => {
      if (value !== '') cmd.push(`${key}:${value}`);
    });
    const answer = await sendChange(this.api, this.i18n, pid, cmd);
    if (answer.ok) {
      if (answer.message) this.toast.show(answer.message);
      this.loadValues(id);
    }
    return answer;
  }

  /**
   * A level of a plugin menu: `<tag> items 0 200 item_id:… [search:…] want_url:1` — the LMS answer for clients that
   * are not Jive. The words of a search travel in the item id, as the LMS makes it.
   */
  async browse(tag: string, itemId: string | null, search: string | null): Promise<MenuLevel> {
    const cmd: (string | number)[] = [tag, 'items', 0, 200, 'want_url:1'];
    if (itemId) cmd.push(`item_id:${itemId}`);
    if (search) cmd.push(`search:${search}`);
    const res = await firstValueFrom(this.api.request<FeedAnswer>(this.player.activePlayer().playerid, cmd));
    return {
      title: String(res?.title ?? ''),
      count: Number(res?.count ?? 0),
      entries: (res?.loop_loop ?? []).map(mapFeedEntry)
    };
  }

  /** plays an entry of a plugin menu on the active player: `<tag> playlist play|insert|add item_id:…` */
  play(tag: string, entry: MenuEntry, mode: 'play' | 'insert' | 'add'): void {
    const pid = this.player.activePlayer().playerid;
    if (!pid) {
      this.toast.show(this.i18n.t('msg.no-active-player'));
      return;
    }
    this.api.request(pid, [tag, 'playlist', mode, `item_id:${entry.id}`]).subscribe({
      next: () =>
        this.toast.show(
          mode === 'play' ? this.i18n.t('msg.playing', { p0: entry.name }) : mode === 'insert' ? this.i18n.t('msg.entry-next', { p0: entry.name }) : this.i18n.t('msg.entry-added', { p0: entry.name })
        ),
      error: () => this.toast.show(this.i18n.t('msg.not-played'))
    });
  }

  action(name: string | undefined): SchemaAction | undefined {
    return this.schema()?.actions.find(a => a.name === name);
  }

  /** Whether a plugin with the given id is loaded and active in this server run */
  isActive(id: string): boolean {
    return this.plugins().some(p => p.id === id && p.active);
  }

  /** the errors of the fields of a scope, by key */
  errorsOf(scope: 'server' | 'player'): Record<string, string> {
    return errorsOf(this.fieldErrors(), scope);
  }

  /** {@link choices} for the form, bound to this store */
  readonly choicesOf = (field: SchemaField): string[] => this.choices(field);

  /** the options of a field with choicesFrom, e.g. "accounts.username" in the server-wide values */
  choices(field: SchemaField): string[] {
    if (field.choices) return field.choices;
    if (!field.choicesFrom) return [];
    const [list, key] = field.choicesFrom.split('.');
    const entries = this.values().server?.[list];
    return Array.isArray(entries) ? entries.map(e => String(e?.[key] ?? '')).filter(Boolean) : [];
  }
}
