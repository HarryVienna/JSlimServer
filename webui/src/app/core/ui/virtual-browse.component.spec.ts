import { CdkVirtualScrollViewport } from '@angular/cdk/scrolling';
import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ScrollMemory } from './scroll-memory.service';
import { VirtualBrowseComponent } from './virtual-browse.component';

@Component({
  imports: [VirtualBrowseComponent],
  template: `
    <app-virtual-browse [items]="items()" [memoryKey]="key()">
      <ng-template let-item><div class="item">{{ item }}</div></ng-template>
    </app-virtual-browse>
  `
})
class Page {
  readonly items = signal<number[]>([]);
  readonly key = signal('albums?sort=album');
}

/** the page has no layout in the test: every element is 50 px high and wide (see beforeEach) */
class ResizeObserverStandIn {
  observe(): void {}
  disconnect(): void {}
}

const LIST = Array.from({ length: 100 }, (_, i) => i);

/** what the effects, a frame and the timers of the list have done */
async function drawn(fixture: { detectChanges(): void }): Promise<void> {
  for (let i = 0; i < 4; i++) {
    fixture.detectChanges();
    await new Promise(resolve => setTimeout(resolve, 20));
  }
}

describe('VirtualBrowseComponent: the position of a list', () => {
  beforeEach(() => {
    vi.stubGlobal('ResizeObserver', ResizeObserverStandIn);
    // jsdom does not scroll
    Object.defineProperty(Element.prototype, 'scrollTo', { value: () => {}, configurable: true, writable: true });
    vi.spyOn(Element.prototype, 'getBoundingClientRect').mockReturnValue(
      { height: 50, width: 50, top: 0, left: 0, right: 50, bottom: 50, x: 0, y: 0, toJSON: () => ({}) } as DOMRect);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('back to a list that is read anew: its kept position once its items have come', async () => {
    TestBed.inject(ScrollMemory).save('albums?sort=album', 500);
    const scrolled = vi.spyOn(CdkVirtualScrollViewport.prototype, 'scrollToOffset');
    const fixture = TestBed.createComponent(Page);
    await drawn(fixture);

    fixture.componentInstance.items.set(LIST);
    await drawn(fixture);
    expect(scrolled).toHaveBeenCalledWith(500);
  });

  it('another list: no position of the old one is kept under its key while the old items are still shown', async () => {
    const memory = TestBed.inject(ScrollMemory);
    vi.spyOn(CdkVirtualScrollViewport.prototype, 'measureScrollOffset').mockReturnValue(300);
    const fixture = TestBed.createComponent(Page);
    fixture.componentInstance.items.set(LIST);
    await drawn(fixture);

    fixture.componentInstance.key.set('albums?sort=new');
    await drawn(fixture);
    const list = fixture.debugElement.children[0].componentInstance as VirtualBrowseComponent<number>;
    list.keep();
    expect(memory.get('albums?sort=new')).toBe(0);
  });
});
