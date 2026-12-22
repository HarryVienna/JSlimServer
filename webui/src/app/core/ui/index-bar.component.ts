import { Component, DestroyRef, ElementRef, computed, inject, input, output, signal } from '@angular/core';
import { I18nService } from '../i18n/i18n.service';

/** An entry of the bar: what it shows and the key it jumps to (a dot stands for a key it leaves out) */
interface BarEntry {
  label: string;
  key: string;
  dot: boolean;
}

/** the height of one entry, as in the styles (.az-btn, index-bar.component.scss) */
const ENTRY_HEIGHT = 20;

/**
 * The jump bar beside a long list (A–Z, decades): the keys in the order of the list. When they do not fit the height,
 * it shows every second (third …) key with a dot between them like iOS — a dot jumps to the key it stands for — so
 * the bar always fits and is never cut off.
 */
@Component({
  selector: 'app-index-bar',
  styleUrl: './index-bar.component.scss',
  host: { '[title]': "i18n.t('common.quick-jump')" },
  template: `
    @for (entry of entries(); track $index) {
      <button
        class="az-btn"
        [class.az-dot]="entry.dot"
        [class.active]="!entry.dot && active() === entry.key"
        [attr.aria-label]="entry.key"
        (click)="jump.emit(entry.key)">
        {{ entry.label }}
      </button>
    }
  `
})
export class IndexBarComponent {
  readonly i18n = inject(I18nService);
  readonly keys = input.required<string[]>();
  readonly active = input<string>('');
  readonly jump = output<string>();

  private readonly height = signal(0);

  readonly entries = computed<BarEntry[]>(() => {
    const keys = this.keys();
    const capacity = Math.max(3, Math.floor(this.height() / ENTRY_HEIGHT));
    if (!this.height() || keys.length <= capacity) return keys.map(key => ({ label: key, key, dot: false }));
    // every step-th key with a dot between two of them: 2·⌈n/step⌉ − 1 entries must fit
    const step = Math.max(2, Math.ceil((2 * keys.length) / (capacity + 1)));
    const result: BarEntry[] = [];
    for (let i = 0; i < keys.length; i += step) {
      result.push({ label: keys[i], key: keys[i], dot: false });
      const next = i + step;
      if (next < keys.length || i + 1 < keys.length) {
        const middle = Math.min(i + Math.ceil(step / 2), keys.length - 1);
        if (middle > i && (next >= keys.length || middle < next)) result.push({ label: '•', key: keys[middle], dot: true });
      }
    }
    return result;
  });

  constructor() {
    const host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
    const observer = new ResizeObserver(entries => this.height.set(entries[0]?.contentRect.height ?? 0));
    observer.observe(host);
    inject(DestroyRef).onDestroy(() => observer.disconnect());
  }
}
