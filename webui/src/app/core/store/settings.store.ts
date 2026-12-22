import { Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { RawRescanProgress } from '../api/lms-raw';
import { readScanProgress } from '../api/lms-mappers';
import { ServerStatusAnswer } from '../api/lms-raw';
import { I18nService } from '../i18n/i18n.service';
import { LmsApiService } from '../api/lms-api.service';
import { ServerHealth } from '../api/server-health.service';
import { ToastService } from '../toast.service';
import { PlayerStore } from './player.store';
import { SchemaField, SettingsForm } from '../models/settings-schema';
import { errorsAfter, errorsOf, sendSetting } from './setting-changes';
import { Latest } from './latest';

/**
 * A page of the settings: a record of the form (`library`, `audio` …) with its label and help, or the fields that lie
 * in no record (`general`, under the title of the form)
 */
export interface SettingsPage {
  id: string;
  title: string;
  help?: string;
  fields: SchemaField[];
  /** the path of its fields in the values: `library.` — empty for the fields without a record */
  prefix: string;
}

type Values = Record<string, unknown>;
/** the areas of the settings tabs: the library's, the server's and the active player's (the plugins have their own) */
export type SettingsScope = 'library' | 'server' | 'player';

/** the id of the page of the fields that lie in no record */
export const GENERAL_PAGE = 'general';

/**
 * The settings of the library, the server and the active player, drawn from the server's description
 * (`settings schema|get|set`): pages, fields, options, limits and texts all come from the server; errors stand at their field. And the
 * scanner (rescan, rescanprogress).
 */
@Injectable({ providedIn: 'root' })
export class SettingsStore {
  private i18n = inject(I18nService);
  private api = inject(LmsApiService);
  private player = inject(PlayerStore);
  private toast = inject(ToastService);
  private health = inject(ServerHealth);

  /** the description of each area, as the server gives it */
  readonly forms = signal<Record<SettingsScope, SettingsForm | null>>({ library: null, server: null, player: null });
  /** the values of each area */
  readonly values = signal<Record<SettingsScope, Values>>({ library: {}, server: {}, player: {} });
  /** the errors of the last change of a field, by `<scope>.<path>` */
  readonly fieldErrors = signal<Record<string, string>>({});

  readonly activeSettingsScope = signal<SettingsScope | 'plugin'>('library');
  readonly activeSettingsAreaId = signal<string>('library');

  /**
   * Started here, until the server's status says so (or the poll finds it already done): the button stays off from the
   * click on, before the push arrives
   */
  private readonly scanRequested = signal<boolean>(false);
  /** a scan runs: the server's status says so (pushed: start and end of any scan), or one was just started */
  readonly scannerRunning = computed<boolean>(() => this.player.scanning() || this.scanRequested());
  readonly scannerProgress = signal<number>(0);
  readonly scannerStepName = signal<string>('');
  /** the files found so far while the total is not known yet (discovery; the LMS gives -1 per cent then) */
  readonly scannerFound = signal<number>(0);

  private scanPollTimer: ReturnType<typeof setInterval> | undefined;
  /** loaded once a view showed them: from then on the player's settings follow the active player */
  private shown = false;
  /** the newest form and values of each scope; those of the player for the player they name */
  private readonly latest = new Latest<`form:${SettingsScope}` | `values:${SettingsScope}`>();

  /** the pages of the scope shown (none for the plugins, which have their own tab) */
  readonly scopedPages = computed<SettingsPage[]>(() => {
    const scope = this.activeSettingsScope();
    if (scope === 'plugin') return [];
    return pagesOf(this.forms()[scope]);
  });

  readonly currentPage = computed<SettingsPage | null>(() => {
    const pages = this.scopedPages();
    return pages.find(p => p.id === this.activeSettingsAreaId()) ?? pages[0] ?? null;
  });

  constructor() {
    // the progress is asked for only while a scan runs and the server can be reached; no push carries it
    effect(() => {
      const poll = this.scannerRunning() && !this.health.offline();
      untracked(() => (poll ? this.startScannerPolling() : this.stopScannerPolling()));
    });
    // the beginning and the end of a scan, whoever started it
    let wasRunning = false;
    effect(() => {
      const running = this.scannerRunning();
      untracked(() => {
        if (running && !wasRunning) {
          this.scannerProgress.set(0);
          this.scannerStepName.set('');
          this.scannerFound.set(0);
        } else if (!running && wasRunning) {
          this.scannerProgress.set(100);
          this.toast.show(this.i18n.t('msg.scan-done'));
        }
        wasRunning = running;
      });
    });
    effect(() => {
      // the server's status took over
      if (this.player.scanning()) untracked(() => this.scanRequested.set(false));
    });
    effect(() => {
      const pid = this.player.activePlayerKey();
      // only the player is tracked: loading reads and changes the forms
      untracked(() => {
        if (!this.shown) return;
        if (pid) this.loadPlayerSettings(pid);
        else this.clearPlayerSettings();
      });
    });
  }

  show(): void {
    this.shown = true;
    this.loadServerSettings();
    const pid = this.player.activePlayer().playerid;
    if (pid) this.loadPlayerSettings(pid);
  }

  /** the descriptions of the library's and the server's settings, then their values */
  loadServerSettings(): void {
    for (const scope of ['library', 'server'] as const) {
      this.latest.ask(`form:${scope}`, this.api.request<SettingsForm>('', ['settings', 'schema', scope])).subscribe({
        next: form => this.setForm(scope, form ?? null),
        error: () => this.setForm(scope, null)
      });
      this.loadValues(scope);
    }
  }

  /** the description of the player's settings — what its device has —, then their values */
  loadPlayerSettings(playerId: string): void {
    this.setForm('player', null);
    this.setValues('player', {});
    this.latest.ask('form:player', this.api.request<SettingsForm>(playerId, ['settings', 'schema', 'player'])).subscribe({
      next: form => this.setForm('player', form ?? null),
      error: () => this.setForm('player', null)
    });
    this.loadValues('player');
  }

  /** no player any more: no settings of a player, also none on their way */
  private clearPlayerSettings(): void {
    this.latest.drop('form:player', 'values:player');
    this.setForm('player', null);
    this.setValues('player', {});
  }

  private setForm(scope: SettingsScope, form: SettingsForm | null): void {
    this.forms.update(forms => ({ ...forms, [scope]: form }));
  }

  private setValues(scope: SettingsScope, values: Values): void {
    this.values.update(all => ({ ...all, [scope]: values }));
  }

  private loadValues(scope: SettingsScope): void {
    const pid = scope === 'player' ? this.player.activePlayer().playerid : '';
    if (scope === 'player' && !pid) return;
    this.latest.ask(`values:${scope}`, this.api.request<{ values?: Values }>(pid, ['settings', 'get', scope])).subscribe({
      next: res => this.setValues(scope, res?.values ?? {}),
      error: () => {}
    });
  }

  /** the values of a page: those of its record, or all for the fields without a record */
  pageValues(scope: SettingsScope, page: SettingsPage): Values {
    const values = this.values()[scope];
    if (!page.prefix) return values;
    const own = values[page.prefix.slice(0, -1)];
    return typeof own === 'object' && own !== null ? (own as Values) : {};
  }

  /** the errors of a scope by path */
  errorsOf(scope: SettingsScope): Record<string, string> {
    return errorsOf(this.fieldErrors(), scope);
  }

  selectSettingsScope(scope: SettingsScope | 'plugin'): void {
    this.activeSettingsScope.set(scope);
    if (scope === 'plugin') return;
    const first = pagesOf(this.forms()[scope])[0];
    if (first) this.activeSettingsAreaId.set(first.id);
  }

  /**
   * Writes a value as the server takes it from a client (`settings set <scope> <path>:<value>`): the server checks
   * it and answers an error per field; then nothing is stored. The values are read back either way, so the field
   * shows what the server keeps.
   */
  async setValue(scope: SettingsScope, path: string, value: string, label: string): Promise<void> {
    const pid = scope === 'player' ? this.player.activePlayer().playerid : '';
    if (scope === 'player' && !pid) return;
    const answer = await sendSetting(this.api, this.i18n, pid, scope, path, value);
    this.fieldErrors.update(errors => errorsAfter(errors, path, answer, `${scope}.`));
    if (answer.ok) {
      this.toast.show(this.i18n.t(scope === 'player' ? 'msg.player-saved-key' : 'msg.saved-key', { p0: label }));
      // the language of the WebUI follows the server's at once, and with it the texts of the server: the forms are
      // asked for in it (Accept-Language), so only once it is set
      if (scope === 'server' && path === 'text.language') {
        await this.i18n.use(value.toUpperCase() === 'DE' ? 'de' : 'en');
        this.reloadForms();
        return;
      }
    }
    this.loadValues(scope);
  }

  /** the descriptions again, in the language of the WebUI (their texts come from the server) */
  private reloadForms(): void {
    this.loadServerSettings();
    const pid = this.player.activePlayer().playerid;
    if (pid) this.loadPlayerSettings(pid);
  }

  // Scanner

  triggerRescan(mode: 'changes' | 'playlists' | 'wipe'): void {
    const cmd = mode === 'wipe' ? ['wipecache'] : mode === 'playlists' ? ['rescan', 'playlists'] : ['rescan'];
    const label =
      mode === 'wipe'
        ? this.i18n.t('msg.scan-wipe')
        : mode === 'playlists'
          ? this.i18n.t('msg.scan-playlists')
          : this.i18n.t('msg.scan-changes');

    this.api.request('', cmd).subscribe({
      next: () => {
        this.scanRequested.set(true);
        this.toast.show(this.i18n.t('msg.scan-started', { p0: label }));
      },
      error: () => this.toast.show(this.i18n.t('msg.scan-not-started'))
    });
  }

  /** the progress of the running scan: per cent and step, without a total the count found so far */
  private pollScannerProgress(): void {
    this.api.request<RawRescanProgress>('', ['rescanprogress']).subscribe({
      next: res => {
        const scan = readScanProgress(res);
        if (!scan.running) {
          // over before its push came (or the push is still on its way): whether a scan runs is the push's to say
          this.scanRequested.set(false);
          return;
        }
        this.scannerProgress.set(scan.percent);
        this.scannerStepName.set(scan.step);
        // without a total: the count of what was found (serverstatus progressdone; no push carries it)
        if (scan.percent < 0) {
          this.api.request<ServerStatusAnswer>('', ['serverstatus', 0, 0]).subscribe({
            next: status => this.scannerFound.set(Number(status?.progressdone ?? 0)),
            error: () => {}
          });
        }
      },
      // the server is gone: the banner says so, and the polling stops with offline()
      error: () => {}
    });
  }

  private startScannerPolling(): void {
    if (this.scanPollTimer !== undefined) return;
    this.pollScannerProgress();
    this.scanPollTimer = setInterval(() => this.pollScannerProgress(), 1500);
  }

  private stopScannerPolling(): void {
    clearInterval(this.scanPollTimer);
    this.scanPollTimer = undefined;
  }
}

/**
 * The pages of a form: the fields that lie in no record under its title, then each record of it in the order of the
 * server's description
 */
export function pagesOf(form: SettingsForm | null): SettingsPage[] {
  if (!form) return [];
  const pages: SettingsPage[] = [];
  const loose = form.fields.filter(f => f.type !== 'record');
  if (loose.length > 0) pages.push({ id: GENERAL_PAGE, title: form.title, help: form.help, fields: loose, prefix: '' });
  for (const field of form.fields) {
    if (field.type !== 'record') continue;
    pages.push({ id: field.key, title: field.label ?? field.key, help: field.help, fields: field.fields ?? [],
      prefix: field.key + '.' });
  }
  return pages;
}
