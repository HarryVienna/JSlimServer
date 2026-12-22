import { CdkVirtualScrollViewport, ScrollingModule } from '@angular/cdk/scrolling';
import { NgTemplateOutlet } from '@angular/common';
import { ScrollMemory } from './scroll-memory.service';
import {
  Component,
  DestroyRef,
  ElementRef,
  TemplateRef,
  afterRenderEffect,
  computed,
  contentChild,
  effect,
  inject,
  input,
  signal,
  untracked,
  viewChild
} from '@angular/core';

/** the horizontal padding of the rows and the gap of the tiles, as in the styles (.vbrowse) */
const PAD_X = 48;
const GAP = 20;

/**
 * A long list of a library view (albums, artists) that draws only what can be seen: a list draws one item per
 * row, tiles as many as the width holds. All items are loaded — sorting, filtering and jumping need no request — but
 * only some 30 rows are in the page. The height of a row is measured from the first one drawn, so cards and fonts
 * may change without a number here. jump() goes to the first item of a key (letter, decade); activeKey() is the key
 * of the top row.
 *
 *   <app-virtual-browse #vb [items]="albums" [mode]="mode" [keyOf]="keyOf" [tileMin]="175">
 *     <ng-template let-album> … </ng-template>
 *   </app-virtual-browse>
 */
@Component({
  selector: 'app-virtual-browse',
  imports: [ScrollingModule, NgTemplateOutlet],
  host: { class: 'vbrowse-host' },
  template: `
    <cdk-virtual-scroll-viewport class="vbrowse" [class.vbrowse-grid]="mode() === 'grid'" [itemSize]="rowHeight()"
      minBufferPx="800" maxBufferPx="1600" (scrolledIndexChange)="scrolled($event)" (scroll)="keep()">
      <div *cdkVirtualFor="let row of rows(); trackBy: trackRow" class="vrow"
        [class.vrow-grid]="mode() === 'grid'" [class.vrow-list]="mode() === 'list'"
        [style.grid-template-columns]="mode() === 'grid' ? 'repeat(' + columns() + ', minmax(0, 1fr))' : null">
        @for (item of row; track $index) {
          <ng-container *ngTemplateOutlet="itemTemplate(); context: { $implicit: item }" />
        }
      </div>
    </cdk-virtual-scroll-viewport>
  `
})
export class VirtualBrowseComponent<T> {
  readonly items = input.required<T[]>();
  readonly mode = input<'list' | 'grid'>('list');
  /** the jump key of an item; '' none */
  readonly keyOf = input<(item: T) => string>(() => '');
  /** the smallest width of a tile in px */
  readonly tileMin = input<number>(175);
  /**
   * The place of the list (its sort and filters): its position is kept when it is left. The same list has the same
   * key, another list another one — a new key is a new list, shown from its kept position (the top if none).
   */
  readonly memoryKey = input<string>('');
  private readonly memory = inject(ScrollMemory);
  /** the list whose position is still to be shown, once its items have come and its rows have their height */
  private restoreFor: string | null = null;
  /** the items shown when the key changed: those of the old list, not to be scrolled for the new one */
  private itemsBefore: T[] | null = null;

  readonly itemTemplate = contentChild.required(TemplateRef);
  private readonly viewport = viewChild.required(CdkVirtualScrollViewport);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;

  private readonly width = signal(0);
  /** the measured height of a row; a first guess until one is drawn */
  readonly rowHeight = signal(66);
  readonly activeKey = signal('');

  readonly columns = computed(() => {
    if (this.mode() === 'list') return 1;
    return Math.max(1, Math.floor((this.width() - PAD_X + GAP) / (this.tileMin() + GAP)));
  });

  readonly rows = computed<T[][]>(() => {
    const items = this.items();
    const n = this.columns();
    const rows: T[][] = [];
    for (let i = 0; i < items.length; i += n) rows.push(items.slice(i, i + n));
    return rows;
  });

  /** the first row of each key */
  private readonly keyRows = computed(() => {
    const map = new Map<string, number>();
    const keyOf = this.keyOf();
    this.rows().forEach((row, r) => {
      for (const item of row) {
        const key = keyOf(item);
        if (key && !map.has(key)) map.set(key, r);
      }
    });
    return map;
  });

  private jumping = false;
  /** the timers and the frame on their way: gone with the list */
  private jumpTimer: ReturnType<typeof setTimeout> | undefined;
  private restoreTimer: ReturnType<typeof setTimeout> | undefined;
  private frame: number | undefined;
  /** a nudge for the measuring effect: the rows are drawn by the viewport after it, without a signal of their own */
  private readonly drawn = signal(0);

  constructor() {
    const observer = new ResizeObserver(entries => {
      const w = entries[0]?.contentRect.width ?? 0;
      if (w && Math.abs(w - this.width()) > 1) this.width.set(w);
    });
    observer.observe(this.host);
    inject(DestroyRef).onDestroy(() => {
      observer.disconnect();
      clearTimeout(this.jumpTimer);
      clearTimeout(this.restoreTimer);
      if (this.frame !== undefined) cancelAnimationFrame(this.frame);
    });

    // a list (the first, or another sort or filter): its position is to be shown once its items have come; new items
    // of the same list (loaded, read again after a scan) leave the position as it is
    let first = true;
    effect(() => {
      const key = this.memoryKey();
      untracked(() => {
        // the first list may be there already (back to a view whose list is loaded); another one comes after its key
        this.itemsBefore = first ? null : this.items();
        first = false;
        this.restoreFor = key;
      });
    });

    // the height of a row: measured from the first one drawn (tiles change with the width)
    afterRenderEffect(() => {
      this.rows();
      this.columns();
      this.drawn();
      const first = this.host.querySelector<HTMLElement>('.vrow');
      const h = first ? Math.round(first.getBoundingClientRect().height) : 0;
      // items but no row yet (a view built anew with its list already loaded): look again after the viewport drew
      if (h === 0 && this.items().length > 0) {
        this.frame = requestAnimationFrame(() => this.drawn.update(n => n + 1));
        return;
      }
      if (h > 0 && Math.abs(h - this.rowHeight()) > 1) {
        this.rowHeight.set(h);
        this.viewport().checkViewportSize();
      }
      // a list shown: its kept position (or the top), once its own items are there and the rows have their height
      const items = this.items();
      if (h > 0 && this.restoreFor !== null && items.length > 0 && items !== this.itemsBefore) {
        const offset = this.restoreFor ? this.memory.get(this.restoreFor) : 0;
        this.restoreFor = null;
        clearTimeout(this.restoreTimer);
        this.restoreTimer = setTimeout(() => this.viewport().scrollToOffset(offset));
      }
    });
  }

  /** to the first item of a key */
  jump(key: string): void {
    const row = this.keyRows().get(key);
    if (row === undefined) return;
    this.activeKey.set(key);
    this.jumping = true;
    this.viewport().scrollToIndex(row, 'smooth');
    clearTimeout(this.jumpTimer);
    this.jumpTimer = setTimeout(() => (this.jumping = false), 600);
  }

  /**
   * The position of the list, kept while it scrolls (when it is left the element is gone already) — not while the
   * position of the list is still to be shown: until then the rows may be those of the list before
   */
  keep(): void {
    if (this.memoryKey() && this.restoreFor === null) this.memory.save(this.memoryKey(), this.viewport().measureScrollOffset());
  }

  scrolled(row: number): void {
    if (this.jumping) return;
    const first = this.rows()[row]?.[0];
    if (first !== undefined) this.activeKey.set(this.keyOf()(first));
  }

  trackRow = (index: number) => index;
}
