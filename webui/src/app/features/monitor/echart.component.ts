import {
  Component,
  DestroyRef,
  ElementRef,
  afterNextRender,
  effect,
  inject,
  input,
  viewChild
} from '@angular/core';
import * as echarts from 'echarts/core';
import { LineChart } from 'echarts/charts';
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components';
import { CanvasRenderer } from 'echarts/renderers';
import type { EChartsCoreOption } from 'echarts/core';

echarts.use([LineChart, GridComponent, TooltipComponent, LegendComponent, CanvasRenderer]);

/**
 * Thin Signal-driven Apache ECharts wrapper: tree-shaken to line charts + canvas renderer, automatically resizes
 * with its container and disposes cleanly on destroy.
 */
@Component({
  selector: 'app-echart',
  host: { style: 'display: block; width: 100%;' },
  template: `<div #host class="echart-host" [style.height.px]="height()"></div>`
})
export class EchartComponent {
  readonly option = input.required<EChartsCoreOption>();
  readonly height = input<number>(210);

  private readonly host = viewChild<ElementRef<HTMLDivElement>>('host');
  private readonly destroyRef = inject(DestroyRef);

  private chart: echarts.ECharts | null = null;
  private resizeObserver: ResizeObserver | null = null;

  constructor() {
    afterNextRender(() => {
      const el = this.host()?.nativeElement;
      if (!el || !canRenderCanvas()) return;
      this.chart = echarts.init(el, undefined, { renderer: 'canvas' });
      this.chart.setOption(this.option(), { notMerge: true, lazyUpdate: true });

      if (typeof ResizeObserver !== 'undefined') {
        this.resizeObserver = new ResizeObserver(() => this.chart?.resize());
        this.resizeObserver.observe(el);
      }
    });

    effect(() => {
      const opt = this.option();
      if (this.chart) {
        this.chart.setOption(opt, { notMerge: true, lazyUpdate: true });
      }
    });

    this.destroyRef.onDestroy(() => {
      this.resizeObserver?.disconnect();
      this.resizeObserver = null;
      this.chart?.dispose();
      this.chart = null;
    });
  }
}

function canRenderCanvas(): boolean {
  if (typeof document === 'undefined' || (typeof navigator !== 'undefined' && /jsdom/i.test(navigator.userAgent))) {
    return false;
  }
  try {
    const canvas = document.createElement('canvas');
    return typeof canvas.getContext === 'function' && canvas.getContext('2d') !== null;
  } catch {
    return false;
  }
}
