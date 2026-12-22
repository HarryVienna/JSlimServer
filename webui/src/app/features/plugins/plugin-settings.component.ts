import { Component, computed, inject, signal } from '@angular/core';
import { I18nService } from '../../core/i18n/i18n.service';
import { TPipe } from '../../core/i18n/t.pipe';
import { Router } from '@angular/router';
import { SchemaField } from '../../core/models/settings-schema';
import { PlayerStore } from '../../core/store/player.store';
import { PluginsStore, SchemaAction } from '../../core/store/plugins.store';
import { ToastService } from '../../core/toast.service';
import { ActionDialogComponent } from './action-dialog.component';
import { ActionRequest, SchemaFormComponent } from '../../core/ui/schema-form.component';

function collectFieldActions(fields: SchemaField[], into: Set<string>): void {
  for (const field of fields) {
    if (field.add) into.add(field.add);
    if (field.remove) into.add(field.remove);
    if (field.items) collectFieldActions([field.items], into);
    if (field.fields) collectFieldActions(field.fields, into);
  }
}

/**
 * The plugins in the settings: the list of the server's plugins on the left, the chosen one on the right — its
 * description, the switch, its settings (server-wide and for the active player) drawn from their description, and
 * the dialogs of its actions. Knows no plugin.
 */
@Component({
  selector: 'app-plugin-settings',
  styleUrl: './plugin-settings.component.scss',
  imports: [TPipe, SchemaFormComponent, ActionDialogComponent],
  host: { style: 'display: contents' },
  template: `
    <div class="settings-layout">
      <aside class="settings-subnav">
        @for (plugin of plugins.plugins(); track plugin.id) {
          <button class="subnav-btn" [class.active]="plugins.selectedId() === plugin.id" (click)="open(plugin.id)">
            <span class="area-title">{{ plugin.name }}</span>
            <small class="area-tag">{{ (plugin.active ? (plugin.enabled ? 'plugin-settings.on' : 'plugin-settings.off-after-restart') : (plugin.enabled ? 'plugin-settings.on-after-restart' : 'plugin-settings.off')) | t }}</small>
          </button>
        } @empty {
          <p class="area-desc" style="padding: 0.75rem;">{{ 'plugin-settings.der-server-hat-keine-plugins' | t }}</p>
        }
      </aside>

      <div class="settings-card generic-form-card">
        @if (selected(); as plugin) {
          <div class="area-header">
            <div>
              <h3>{{ plugin.name }}</h3>
              <p class="area-desc" [innerHTML]="plugin.description"></p>
            </div>
            <span class="schema-badge">{{ plugin.id }}</span>
          </div>

          <div class="generic-fields">
            <div class="generic-field-row">
              <div class="field-label-col">
                <label>{{ 'plugin-settings.plugin-eingeschaltet' | t }}</label>
                <small class="field-help">{{ 'plugin-settings.wirksam-nach-einem-neustart-des' | t }}</small>
              </div>
              <div class="field-control-col">
                <label class="check-item">
                  <input type="checkbox" [checked]="plugin.enabled" (change)="plugins.setEnabled(plugin, $any($event.target).checked)" />
                  <span>{{ (plugin.enabled ? 'common.enabled' : 'common.disabled') | t }}</span>
                </label>
                @if (plugin.enabled !== plugin.active) {
                  <small class="field-error">{{ 'plugin-settings.neustart-des-servers-notig' | t }}</small>
                  @if (plugins.canRestart()) {
                    <button type="button" class="btn-secondary-sm restart-btn" (click)="plugins.restartServer()">
                      {{ 'plugin-settings.jetzt-neu-starten' | t }}
                    </button>
                  }
                }
              </div>
            </div>
          </div>

          @if (plugin.active) {
            @for (area of plugins.schema()?.areas ?? []; track area.scope) {
              @if (area.scope === 'server' || player.activePlayer().playerid) {
                <h4 class="plugin-area-title">
                  {{ area.scope === 'server' ? ('plugin-settings.for-server' | t) : ('plugin-settings.for-player' | t: { p0: player.activePlayer().name }) }}
                </h4>
                <app-schema-form
                  [fields]="area.fields"
                  [values]="area.scope === 'server' ? plugins.values().server : plugins.values().player"
                  [errors]="plugins.errorsOf(area.scope)"
                  [choices]="plugins.choicesOf"
                  (save)="plugins.setValue(area.scope, $event.key, $event.value)"
                  (requestAction)="onAction($event)" />
              }
            }
            @if (standaloneActions().length) {
              <h4 class="plugin-area-title">{{ 'plugin-settings.actions' | t }}</h4>
              <div class="plugin-actions">
                @for (action of standaloneActions(); track action.name) {
                  <button
                    type="button"
                    class="btn-secondary-sm"
                    [disabled]="runningAction() === action.name"
                    (click)="runStandalone(action)">
                    {{ action.title }}
                  </button>
                }
              </div>
            }
          } @else {
            <p class="area-desc">{{ 'plugin-settings.das-plugin-ist-nicht-geladen' | t }}</p>
          }
        } @else {
          <p class="area-desc">{{ 'plugin-settings.ein-plugin-links-auswahlen' | t }}</p>
        }
      </div>
    </div>

    @if (dialog(); as d) {
      <app-action-dialog [action]="d.action" [prefill]="d.prefill" (closed)="dialog.set(null)" />
    }
  `
})
export class PluginSettingsComponent {
  private i18n = inject(I18nService);
  readonly plugins = inject(PluginsStore);
  readonly player = inject(PlayerStore);
  private toast = inject(ToastService);
  private router = inject(Router);

  readonly dialog = signal<{ action: SchemaAction; prefill: Record<string, string> } | null>(null);
  readonly runningAction = signal<string | null>(null);

  readonly selected = computed(() => this.plugins.plugins().find(p => p.id === this.plugins.selectedId()) ?? null);

  /** Actions declared by the plugin that are not already bound to a specific field's add/remove controls */
  readonly standaloneActions = computed<SchemaAction[]>(() => {
    const schema = this.plugins.schema();
    if (!schema?.actions?.length) return [];
    const fieldActions = new Set<string>();
    for (const area of schema.areas ?? []) {
      collectFieldActions(area.fields ?? [], fieldActions);
    }
    const hasPlayer = !!this.player.activePlayer().playerid;
    return schema.actions.filter(action =>
      !fieldActions.has(action.name) && (action.scope === 'server' || hasPlayer)
    );
  });

  open(id: string): void {
    this.router.navigate(['/settings/plugins', id]);
  }

  async runStandalone(action: SchemaAction): Promise<void> {
    if (action.params.length > 0) {
      this.dialog.set({ action, prefill: {} });
      return;
    }
    this.runningAction.set(action.name);
    try {
      const answer = await this.plugins.runAction(action, {});
      if (!answer.ok) {
        this.toast.show(answer.error ?? this.i18n.t('msg.not-done'));
      }
    } finally {
      this.runningAction.set(null);
    }
  }

  async onAction(request: ActionRequest): Promise<void> {
    const action = this.plugins.action(request.action);
    if (!action) return;
    if (!request.direct) {
      this.dialog.set({ action, prefill: request.prefill });
      return;
    }
    // the remove action gets the entry's values for its parameters of the same name (e.g. username)
    const prefill: Record<string, string> = {};
    action.params.forEach(p => {
      if (request.prefill[p.key] !== undefined) prefill[p.key] = request.prefill[p.key];
    });
    const what = Object.values(prefill).join(', ') || action.title;
    if (!confirm(this.i18n.t('msg.confirm-remove', { p0: what }))) return;
    const answer = await this.plugins.runAction(action, prefill);
    if (!answer.ok) this.toast.show(answer.error ?? this.i18n.t('msg.not-done'));
    else if (!answer.message) this.toast.show(this.i18n.t('msg.removed'));
  }
}
