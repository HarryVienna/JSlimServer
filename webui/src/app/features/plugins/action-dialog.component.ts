import { Component, effect, inject, input, output, signal } from '@angular/core';
import { TPipe } from '../../core/i18n/t.pipe';
import { IconComponent } from '../../core/ui/icon.component';
import { PluginsStore, SchemaAction } from '../../core/store/plugins.store';
import { SettingAnswer } from '../../core/models/settings-schema';

/**
 * The dialog of a plugin action (e.g. "add account"): its parameters from the description, a password as a password
 * field, the answer of the server at the fields. The password is only sent, never shown again.
 */
@Component({
  imports: [TPipe, IconComponent],
  selector: 'app-action-dialog',
  host: { style: 'display: contents' },
  template: `
    <div class="popover-backdrop" (click)="closed.emit()"></div>
    <div class="floating-modal">
      <div class="modal-head">
        <h3>{{ action().title }}</h3>
        <button class="icon-btn-sm" [title]="'action-dialog.schliessen' | t" [attr.aria-label]="'action-dialog.schliessen' | t" (click)="closed.emit()"><app-icon name="close" /></button>
      </div>
      @for (param of action().params; track param.key) {
        <div class="form-row" style="margin-bottom: 0.75rem;">
          <label>{{ param.label ?? param.key }}{{ param.optional ? ' (' + ('action-dialog.optional' | t) + ')' : '' }}</label>
          <input
            [type]="param.type === 'password' ? 'password' : 'text'"
            [attr.autocomplete]="param.type === 'password' ? 'new-password' : 'off'"
            [value]="values()[param.key] ?? ''"
            (input)="set(param.key, $any($event.target).value)"
            (keydown.enter)="submit()" />
          @if (answer()?.fieldErrors?.[param.key]; as error) {
            <small class="field-error">{{ error }}</small>
          }
        </div>
      }
      @if (answer()?.error; as error) {
        <p class="field-error" style="margin-bottom: 0.75rem;">{{ error }}</p>
      }
      <div style="display: flex; justify-content: flex-end; gap: 0.5rem;">
        <button class="btn-secondary-sm" (click)="closed.emit()">{{ 'action-dialog.abbrechen' | t }}</button>
        <button class="btn-primary" [disabled]="busy()" (click)="submit()">
          {{ (busy() ? 'action-dialog.checking' : 'action-dialog.run') | t }}
        </button>
      </div>
    </div>
  `
})
export class ActionDialogComponent {
  private plugins = inject(PluginsStore);

  readonly action = input.required<SchemaAction>();
  readonly prefill = input<Record<string, string>>({});
  readonly closed = output<void>();

  readonly values = signal<Record<string, string>>({});
  readonly answer = signal<SettingAnswer | null>(null);
  readonly busy = signal(false);

  constructor() {
    effect(() => this.values.set({ ...this.prefill() }));
  }

  set(key: string, value: string): void {
    this.values.update(v => ({ ...v, [key]: value }));
  }

  async submit(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    const answer = await this.plugins.runAction(this.action(), this.values());
    this.busy.set(false);
    if (answer.ok) this.closed.emit();
    else this.answer.set(answer);
  }
}
