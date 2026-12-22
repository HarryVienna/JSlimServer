import { Component, inject, input, output, signal } from '@angular/core';
import { I18nService } from '../i18n/i18n.service';
import { TPipe } from '../i18n/t.pipe';
import { SchemaField, SchemaOption } from '../models/settings-schema';
import { IconComponent } from './icon.component';

/** A request of the form: open the dialog of this action, optionally filled from a list entry */
export interface ActionRequest {
  action: string;
  prefill: Record<string, string>;
  /** run at once, without a dialog (removing an entry) */
  direct: boolean;
}

/** A change of a field: its path (`audio.bass`), the value as the server takes it from a client, its label */
export interface FieldChange {
  key: string;
  value: string;
  label: string;
}

/** a slider for whole numbers with both limits and a short range; else a number field */
const SLIDER_SPAN = 200;

/** the seconds of the unit in which a duration is shown and entered (`unit` of the schema; seconds without) */
function unitSeconds(field: SchemaField): number {
  return field.unit === 'minutes' ? 60 : field.unit === 'hours' ? 3600 : field.unit === 'days' ? 86400 : 1;
}

/**
 * Draws the fields of a settings area from their description (`pluginsettings schema`, `settings schema`), knowing
 * neither a plugin nor a setting: switches, texts, numbers (a slider within short limits), durations in seconds, times,
 * choices (the options of the server, also from another list), several of a few options as boxes, lists of texts or
 * paths, records within (a heading and their fields; one alone as itself), lists changed only by actions (with add and
 * remove) and secrets (only "set" or not). A change is sent at once as the server takes it; its errors stand at the
 * field.
 */
@Component({
  imports: [TPipe, IconComponent],
  selector: 'app-schema-form',
  styleUrl: './schema-form.component.scss',
  host: { style: 'display: contents' },
  template: `
    <div class="generic-fields" [class.compact]="compact()">
      @for (field of fields(); track field.key) {
        @if (kind(field) === 'record') {
          @if ((field.fields ?? []).length !== 1) {
            <h4 class="schema-group-title">{{ field.label ?? field.key }}</h4>
            @if (field.help) {
              <small class="field-help">{{ field.help }}</small>
            }
          }
          <app-schema-form [fields]="field.fields ?? []" [values]="inner(field)" [errors]="errors()"
            [prefix]="path(field) + '.'" [compact]="compact()" [choices]="choices()"
            (save)="save.emit($event)" (requestAction)="requestAction.emit($event)" />
        } @else {
        <div class="generic-field-row" [class.switch]="kind(field) === 'boolean'"
          [attr.title]="compact() ? field.help : null">
          <div class="field-label-col">
            <label>{{ field.label ?? field.key }}</label>
            @if (field.help) {
              <small class="field-help">{{ field.help }}</small>
            }
          </div>

          <div class="field-control-col">
            @switch (kind(field)) {
              @case ('boolean') {
                <label class="check-item">
                  <input type="checkbox" [checked]="!!value(field)"
                    (change)="send(field, $any($event.target).checked ? '1' : '0')" />
                  <span>{{ (value(field) ? 'common.enabled' : 'common.disabled') | t }}</span>
                </label>
              }
              @case ('select') {
                <select (change)="send(field, $any($event.target).value)">
                  @for (option of options(field); track option.value) {
                    <option [value]="option.value" [selected]="option.value === text(field)">{{ option.label }}</option>
                  }
                </select>
              }
              @case ('boxes') {
                <div class="check-list">
                  @for (option of field.items?.options ?? field.options ?? []; track option.value) {
                    <label class="check-item">
                      <input type="checkbox" [checked]="listValue(field).includes(option.value)"
                        (change)="toggle(field, option.value, $any($event.target).checked)" />
                      <span>{{ option.label }}</span>
                    </label>
                  }
                </div>
              }
              @case ('slider') {
                <div class="range-with-val">
                  <input type="range" [min]="field.min" [max]="field.max" [value]="value(field) ?? field.min"
                    (input)="dragged.set({ key: path(field), value: $any($event.target).value })"
                    (change)="send(field, $any($event.target).value)" />
                  <span>{{ dragged()?.key === path(field) ? dragged()!.value : value(field) }}</span>
                </div>
              }
              @case ('number') {
                <input type="number" [min]="field.min" [max]="field.max" [step]="field.type === 'integer' ? 1 : 'any'"
                  [value]="value(field) ?? ''" [placeholder]="field.none ?? ''"
                  (change)="send(field, $any($event.target).value)" />
              }
              @case ('duration') {
                <span class="with-unit">
                  <input type="number" [min]="field.min" [max]="field.max" step="any" [value]="amount(field)"
                    [placeholder]="field.none ?? ''" (change)="sendAmount(field, $any($event.target).value)" />
                  {{ unitLabel(field) | t }}
                </span>
              }
              @case ('list') {
                <div class="dir-chips">
                  @for (entry of listValue(field); track $index) {
                    <span class="dir-chip" [title]="entry">
                      <app-icon [name]="field.items?.type === 'path' ? 'folder' : 'list'" /><input class="dir-path" type="text" readonly [value]="entry" [attr.aria-label]="entry" />
                      <button class="chip-del" [title]="'schema-form.entfernen' | t" [attr.aria-label]="'schema-form.entfernen' | t" (click)="removeEntry(field, $index)"><app-icon name="close" /></button>
                    </span>
                  }
                  <div class="dir-add">
                    <input type="text"
                      [placeholder]="(field.items?.type === 'path' ? 'settings.pfad-eingeben-z-b-d' : 'settings.eintrag-eingeben') | t"
                      [value]="drafts()[path(field)] ?? ''"
                      (input)="setDraft(field, $any($event.target).value)"
                      (keydown.enter)="addEntry(field)" />
                    <button class="btn-secondary-sm" (click)="addEntry(field)">
                      <app-icon name="add" class="with-text" />{{ (field.items?.type === 'path' ? 'settings.ordner-hinzufugen' : 'schema-form.hinzufugen') | t }}
                    </button>
                  </div>
                </div>
              }
              @case ('entries') {
                <div class="plugin-entries">
                  @for (entry of entries(field); track $index) {
                    <div class="plugin-entry">
                      @for (part of field.items?.fields ?? []; track part.key) {
                        <span class="plugin-entry-part">
                          @if (part.type === 'secret') {
                            <small>{{ part.label ?? part.key }}:</small> {{ (isSet(entry[part.key]) ? 'schema-form.set' : 'schema-form.not-set') | t }}
                          } @else if (entry[part.key] !== null && entry[part.key] !== undefined && entry[part.key] !== '') {
                            <small>{{ part.label ?? part.key }}:</small> <strong>{{ entry[part.key] }}</strong>
                          }
                        </span>
                      }
                      @if (field.remove) {
                        <button class="chip-del" [title]="'schema-form.entfernen' | t" (click)="remove(field, entry)" [attr.aria-label]="'schema-form.entfernen' | t"><app-icon name="close" /></button>
                      }
                    </div>
                  } @empty {
                    <span class="plugin-entry-empty">{{ 'schema-form.keine-eintrage' | t }}</span>
                  }
                  @if (field.add) {
                    <button class="btn-secondary-sm" (click)="add(field)"><app-icon name="add" class="with-text" />{{ 'schema-form.hinzufugen' | t }}</button>
                  }
                </div>
              }
              @case ('secret') {
                @if (field.add || field.remove) {
                  <div class="secret-row">
                    <div class="plugin-entry">
                      <span>{{ (isSet(value(field)) ? 'schema-form.set' : 'schema-form.not-set') | t }}</span>
                      @if (isSet(value(field)) && field.remove) {
                        <button class="chip-del" [title]="'schema-form.entfernen' | t" (click)="remove(field, {})" [attr.aria-label]="'schema-form.entfernen' | t"><app-icon name="close" /></button>
                      }
                    </div>
                    @if (field.add) {
                      <button class="btn-secondary-sm" (click)="add(field)">{{ (isSet(value(field)) ? 'schema-form.andern' : 'schema-form.setzen') | t }}</button>
                    }
                  </div>
                } @else {
                  <span>{{ (isSet(value(field)) ? 'schema-form.set' : 'schema-form.not-set') | t }}</span>
                }
              }
              @case ('readonly') {
                <span class="plugin-entry-empty">{{ value(field) ?? '—' }}</span>
              }
              @default {
                <input [type]="field.type === 'time' ? 'time' : 'text'" [value]="value(field) ?? ''"
                  (change)="send(field, $any($event.target).value)" />
              }
            }
            @if (errors()[path(field)]; as error) {
              <small class="field-error">{{ error }}</small>
            }
          </div>
        </div>
        }
      }
    </div>
  `
})
export class SchemaFormComponent {
  private i18n = inject(I18nService);

  readonly fields = input.required<SchemaField[]>();
  readonly values = input<Record<string, unknown> | undefined>({});
  /** the errors by the path of their field */
  readonly errors = input<Record<string, string>>({});
  /** the path of these fields in the settings: empty at the top, `library.` within a record */
  readonly prefix = input<string>('');
  /** a strip of a few fields: label and control side by side, the help as the tooltip, numbers as fields */
  readonly compact = input<boolean>(false);
  /** the options of a field chosen from another list (choicesFrom), given by its owner */
  readonly choices = input<(field: SchemaField) => string[]>(field => field.choices ?? []);
  readonly save = output<FieldChange>();
  readonly requestAction = output<ActionRequest>();

  /** what is typed into the add line of a list, by path */
  readonly drafts = signal<Record<string, string>>({});
  /** the value of a slider while it is dragged: shown, sent when let go */
  readonly dragged = signal<{ key: string; value: string } | null>(null);

  kind(field: SchemaField): string {
    if (field.readonly && field.type === 'list') return 'entries';
    if (field.type === 'record') return 'record';
    if (field.type === 'secret') return 'secret';
    if (field.type === 'list') {
      if (field.items?.options?.length || field.options?.length) return 'boxes';
      return field.items?.type === 'string' || field.items?.type === 'path' ? 'list' : 'readonly';
    }
    if (field.options?.length || field.type === 'choice') return 'select';
    // a strip has no room for a slider: a number field there
    if (!this.compact() && field.type === 'integer' && field.min !== undefined && field.max !== undefined
      && field.max - field.min <= SLIDER_SPAN) return 'slider';
    if (field.type === 'integer' || field.type === 'number') return 'number';
    return field.type;
  }

  path(field: SchemaField): string {
    return this.prefix() + field.key;
  }

  value(field: SchemaField): unknown {
    return this.values()?.[field.key];
  }

  /** the values of a record within */
  inner(field: SchemaField): Record<string, unknown> {
    const own = this.value(field);
    return typeof own === 'object' && own !== null ? (own as Record<string, unknown>) : {};
  }

  /** the value as the options name it: none as "" */
  text(field: SchemaField): string {
    const value = this.value(field);
    return value === null || value === undefined ? '' : String(value);
  }

  /**
   * The options of a choice: the server's (an enum's with their labels, a form's), else the values of the field's
   * list; an optional one without a "none" of its own gets one, a value none of them has is shown as it is
   */
  options(field: SchemaField): SchemaOption[] {
    let options: SchemaOption[] = field.options?.length
      ? field.options
      : this.choices()(field).map(value => ({ value, label: value }));
    if (field.optional && !options.some(o => o.value === ''))
      options = [{ value: '', label: field.none ?? this.i18n.t('schema-form.keine') }, ...options];
    const now = this.text(field);
    if (!options.some(o => o.value === now)) options = [{ value: now, label: now || '—' }, ...options];
    return options;
  }

  listValue(field: SchemaField): string[] {
    const list = this.value(field);
    return Array.isArray(list) ? list.map(String) : [];
  }

  entries(field: SchemaField): Array<Record<string, unknown>> {
    const list = this.value(field);
    return Array.isArray(list) ? (list as Array<Record<string, unknown>>) : [];
  }

  /** a duration as the server sends it (ISO, PT3S, PT0.5S, PT1M30S) in the unit of the field */
  amount(field: SchemaField): string {
    const iso = this.value(field);
    if (typeof iso !== 'string') return '';
    const m = /^PT(?:(\d+)H)?(?:(\d+)M)?(?:([\d.]+)S)?$/.exec(iso);
    if (!m) return iso;
    const seconds = Number(m[1] ?? 0) * 3600 + Number(m[2] ?? 0) * 60 + Number(m[3] ?? 0);
    return String(seconds / unitSeconds(field));
  }

  /** the text of the unit of a duration */
  unitLabel(field: SchemaField): string {
    return field.unit === 'minutes' ? 'schema-form.minutes' : field.unit === 'hours' ? 'schema-form.hours'
      : field.unit === 'days' ? 'schema-form.days' : 'schema-form.seconds';
  }

  /** a secret as the server shows it: {set: 1} once one is stored (the value itself never leaves the server) */
  isSet(value: unknown): boolean {
    return typeof value === 'object' && value !== null && Number((value as { set?: unknown }).set) === 1;
  }

  send(field: SchemaField, raw: string): void {
    this.dragged.set(null);
    this.save.emit({ key: this.path(field), value: raw, label: field.label ?? field.key });
  }

  /** an amount of the unit of the field as a duration; empty for "none" of an optional one */
  sendAmount(field: SchemaField, raw: string): void {
    this.send(field, raw.trim() === '' ? '' : `PT${Number(raw) * unitSeconds(field)}S`);
  }

  /** a list goes as a JSON array, so that an entry may hold a comma */
  private sendList(field: SchemaField, list: string[]): void {
    this.send(field, JSON.stringify(list));
  }

  toggle(field: SchemaField, option: string, on: boolean): void {
    const list = this.listValue(field).filter(v => v !== option);
    this.sendList(field, on ? [...list, option] : list);
  }

  setDraft(field: SchemaField, text: string): void {
    this.drafts.update(drafts => ({ ...drafts, [this.path(field)]: text }));
  }

  addEntry(field: SchemaField): void {
    const next = (this.drafts()[this.path(field)] ?? '').trim();
    if (!next) return;
    const list = this.listValue(field);
    if (!list.includes(next)) this.sendList(field, [...list, next]);
    this.setDraft(field, '');
  }

  removeEntry(field: SchemaField, index: number): void {
    this.sendList(field, this.listValue(field).filter((_, i) => i !== index));
  }

  add(field: SchemaField): void {
    if (field.add) this.requestAction.emit({ action: field.add, prefill: {}, direct: false });
  }

  /** the remove action gets the entry's values for its parameters of the same name (e.g. username) */
  remove(field: SchemaField, entry: Record<string, unknown>): void {
    if (!field.remove) return;
    const prefill: Record<string, string> = {};
    Object.entries(entry).forEach(([key, value]) => {
      if (value !== undefined && value !== null && typeof value !== 'object') prefill[key] = String(value);
    });
    this.requestAction.emit({ action: field.remove, prefill, direct: true });
  }
}
