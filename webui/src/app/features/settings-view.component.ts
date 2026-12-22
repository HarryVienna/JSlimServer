import { Component, computed, signal, OnInit, inject } from '@angular/core';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import { combineLatest } from 'rxjs';
import { PluginsStore } from '../core/store/plugins.store';
import { PluginSettingsComponent } from './plugins/plugin-settings.component';
import { SchemaFormComponent } from '../core/ui/schema-form.component';
import { PlayerStore } from '../core/store/player.store';
import { SettingsScope, SettingsStore } from '../core/store/settings.store';

/**
 * The settings: the server's and the active player's pages, drawn from the server's description (`settings schema`),
 * and the plugins. Each change is saved at once; an error stands at its field.
 */
@Component({
  selector: 'app-settings-view',
  styleUrl: './settings-view.component.scss',
  imports: [TPipe, IconComponent, PluginSettingsComponent, SchemaFormComponent],
  host: { style: 'display: contents' },
  template: `
    <div class="view-page">
      <div class="view-toolbar sticky-head">
        <div>
          <h1>{{ 'settings.einstellungen' | t }}</h1>
          <p class="view-subtitle">
            {{ 'settings.generischer-formular-renderer-fur-settin' | t }}
          </p>
        </div>
        <div class="settings-scope-bar">
          <button
            [class.active]="settings.activeSettingsScope() === 'library'"
            (click)="showScope('library')">
            <app-icon name="library" class="with-text" />{{ 'settings.library' | t }}
          </button>
          <button
            [class.active]="settings.activeSettingsScope() === 'server'"
            (click)="showScope('server')">
            <app-icon name="server" class="with-text" />{{ 'settings.server-core' | t }}
          </button>
          <button
            [class.active]="settings.activeSettingsScope() === 'player'"
            (click)="showScope('player')">
            <app-icon name="volume" class="with-text" />{{ 'settings.player' | t: { p0: player.activePlayer().name } }}
          </button>
          <button
            [class.active]="settings.activeSettingsScope() === 'plugin'"
            (click)="showScope('plugin')">
            <app-icon name="plugin" class="with-text" />{{ 'settings.plugins' | t }}
          </button>
        </div>
      </div>

      <div class="view-scroll-body">
        @if (settings.activeSettingsScope() === 'plugin') {
          <app-plugin-settings />
        } @else {
        @let scope = formScope();
        <div class="settings-layout">
          <aside class="settings-subnav">
            @for (page of settings.scopedPages(); track page.id) {
              <button
                class="subnav-btn"
                [class.active]="settings.currentPage()?.id === page.id"
                (click)="settings.activeSettingsAreaId.set(page.id)">
                <span class="area-title">{{ page.title }}</span>
              </button>
            }
          </aside>

          <div class="settings-card generic-form-card">
            @if (settings.currentPage(); as page) {
              <div class="area-header">
                <div>
                  <h3>{{ page.title }}</h3>
                  @if (page.help) {
                    <p class="area-desc">{{ page.help }}</p>
                  }
                </div>
                <span class="schema-badge">{{ page.id }}</span>
              </div>

              <app-schema-form
                [fields]="page.fields"
                [values]="settings.pageValues(scope, page)"
                [errors]="settings.errorsOf(scope)"
                [prefix]="page.prefix"
                (save)="settings.setValue(scope, $event.key, $event.value, $event.label)" />

              @if (scope === 'library' && page.id === 'library') {
                <div class="scanner-section">
                  <h4>{{ 'settings.musikbibliothek-durchsuchen' | t }}</h4>
                  <div class="scan-actions">
                    <div class="sort-select-wrap scan-select">
                      <select class="toolbar-select" [value]="scanMode()" (change)="scanMode.set($any($event.target).value)"
                        [disabled]="settings.scannerRunning()">
                        <option value="changes">{{ 'settings.nach-neuen-und-geanderten-musikdateien' | t }}</option>
                        <option value="wipe">{{ 'settings.bibliothek-loschen-und-alles-neu' | t }}</option>
                        <option value="playlists">{{ 'settings.nur-wiedergabelisten-durchsuchen' | t }}</option>
                      </select>
                    </div>
                    <button class="btn-primary" [disabled]="settings.scannerRunning()" (click)="settings.triggerRescan(scanMode())">
                      {{ 'settings.durchsuchen-starten' | t }}
                    </button>
                  </div>
                  @if (settings.scannerRunning()) {
                    <div class="scan-progress-box">
                      <div class="scan-info">
                        <span>{{ settings.scannerStepName() || ('settings.scanning' | t) }}</span>
                        @if (settings.scannerProgress() >= 0) {
                          <strong>{{ settings.scannerProgress() }} %</strong>
                        } @else {
                          <strong>{{ 'settings.gefunden' | t: { p0: settings.scannerFound() } }}</strong>
                        }
                      </div>
                      <div class="progress-bar-bg">
                        <div class="progress-bar-fill" [class.indeterminate]="settings.scannerProgress() < 0"
                          [style.width.%]="settings.scannerProgress() >= 0 ? settings.scannerProgress() : 100"></div>
                      </div>
                    </div>
                  }
                </div>
              }
            } @else if (scope === 'player' && !player.activePlayer().playerid) {
              <p class="area-desc">{{ 'msg.no-active-player' | t }}</p>
            }
          </div>
        </div>
        }
      </div>
    </div>
  `
})
export class SettingsViewComponent implements OnInit {
  /** the kind of scan chosen (like Material: a choice and one button) */
  readonly scanMode = signal<'changes' | 'playlists' | 'wipe'>('changes');

  readonly player = inject(PlayerStore);
  readonly settings = inject(SettingsStore);
  /** the area whose form the tab shows (the plugins tab has none) */
  readonly formScope = computed<SettingsScope>(() => {
    const scope = this.settings.activeSettingsScope();
    return scope === 'plugin' ? 'library' : scope;
  });
  private plugins = inject(PluginsStore);
  private router = inject(Router);
  private route = inject(ActivatedRoute);

  constructor() {
    // /settings/plugins/:id — the plugins tab with the plugin of the URL
    combineLatest([this.route.data, this.route.paramMap])
      .pipe(takeUntilDestroyed())
      .subscribe(([data, params]) => {
        if (!data['plugins']) {
          if (this.settings.activeSettingsScope() === 'plugin') this.settings.selectSettingsScope('library');
          return;
        }
        this.settings.selectSettingsScope('plugin');
        this.plugins.select(params.get('id'));
      });
  }

  ngOnInit(): void {
    this.settings.show();
  }

  showScope(scope: SettingsScope | 'plugin'): void {
    if (scope === 'plugin') {
      this.router.navigate(['/settings/plugins']);
      return;
    }
    this.settings.selectSettingsScope(scope);
    if (this.router.url.startsWith('/settings/plugins')) this.router.navigate(['/settings']);
  }
}
