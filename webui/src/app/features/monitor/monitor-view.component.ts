import { Component, OnInit, computed, inject } from '@angular/core';
import type { EChartsCoreOption } from 'echarts/core';
import { I18nService } from '../../core/i18n/i18n.service';
import { TPipe } from '../../core/i18n/t.pipe';
import { UiStore } from '../../core/store/ui.store';
import { IconComponent } from '../../core/ui/icon.component';
import { EchartComponent } from './echart.component';
import { MetricsSample, StorageMount } from './monitor.models';
import { MonitorRangeMinutes, MonitorStore } from './monitor.store';

interface ChartPalette {
  text: string;
  muted: string;
  grid: string;
  tooltipBg: string;
  tooltipBorder: string;
  accent: string;
  secondary: string;
  success: string;
  warning: string;
  danger: string;
}

const DARK_PALETTE: ChartPalette = {
  text: '#f8fafc',
  muted: '#94a3b8',
  grid: 'rgba(148, 163, 184, 0.14)',
  tooltipBg: 'rgba(15, 23, 42, 0.94)',
  tooltipBorder: 'rgba(148, 163, 184, 0.25)',
  accent: '#38bdf8',
  secondary: '#818cf8',
  success: '#10b981',
  warning: '#f59e0b',
  danger: '#f87171'
};

const LIGHT_PALETTE: ChartPalette = {
  text: '#0f172a',
  muted: '#475569',
  grid: 'rgba(15, 23, 42, 0.1)',
  tooltipBg: 'rgba(255, 255, 255, 0.96)',
  tooltipBorder: 'rgba(15, 23, 42, 0.14)',
  accent: '#0284c7',
  secondary: '#4f46e5',
  success: '#059669',
  warning: '#d97706',
  danger: '#dc2626'
};

/**
 * Live server utilization view (System -> Auslastung): KPI summary strip, four real-time Apache ECharts graphs
 * (CPU, memory, disk I/O, network I/O) and the live JSlimServer process tree table.
 */
@Component({
  selector: 'app-monitor-view',
  styleUrl: './monitor-view.component.scss',
  providers: [MonitorStore],
  imports: [TPipe, IconComponent, EchartComponent],
  host: { style: 'display: contents' },
  template: `
    <div class="view-page">
      <div class="view-toolbar sticky-head">
        <div>
          <h1>{{ 'monitor.title' | t }}</h1>
          @if (store.host(); as host) {
            <p class="view-subtitle">
              {{ host.hostname }} · {{ host.osName }} ({{ host.osArch }}) · {{ 'monitor.cores' | t: { p0: host.cpuCores } }} · Java {{ host.javaVersion }} · {{ 'monitor.uptime' | t }}: {{ formatUptime(host.uptimeSeconds) }}
            </p>
          } @else {
            <p class="view-subtitle">{{ 'monitor.subtitle' | t }}</p>
          }
        </div>
        <div class="monitor-toolbar-actions">
          <span class="live-pill" [class.active]="store.live()">
            <span class="live-dot"></span>
            @if (store.live()) {
              {{ 'monitor.live' | t: { p0: store.sampleIntervalSeconds() } }}
            } @else {
              {{ 'monitor.connecting' | t }}
            }
          </span>
          <div class="range-group" role="group" [attr.aria-label]="'monitor.range' | t">
            @for (r of ranges; track r) {
              <button
                type="button"
                class="range-btn"
                [class.active]="store.rangeMinutes() === r"
                (click)="store.rangeMinutes.set(r)">
                {{ 'monitor.range-min' | t: { p0: r } }}
              </button>
            }
          </div>
        </div>
      </div>

      <div class="view-scroll-body monitor-body">
        @if (store.status() === 'loading') {
          <div class="monitor-state">
            <app-icon name="loading" class="spin" />
            <span>{{ 'monitor.loading' | t }}</span>
          </div>
        } @else if (store.status() === 'error') {
          <div class="monitor-state">
            <app-icon name="warning" />
            <span>{{ 'monitor.error' | t }}</span>
            <button type="button" class="btn-secondary-sm" (click)="store.reload()">{{ 'monitor.retry' | t }}</button>
          </div>
        } @else if (store.current(); as cur) {
          <!-- KPI Summary Strip -->
          <section class="kpi-grid">
            <article class="kpi-card">
              <div class="kpi-head">
                <span class="kpi-label">{{ 'monitor.kpi-cpu' | t }}</span>
                @if (cur.cpu.temperatureCelsius !== null) {
                  <span class="temp-badge" [class.warm]="cur.cpu.temperatureCelsius >= 70" [class.hot]="cur.cpu.temperatureCelsius >= 80">
                    {{ cur.cpu.temperatureCelsius.toFixed(1) }} °C
                  </span>
                }
              </div>
              <div class="kpi-value">{{ cur.cpu.systemPercent.toFixed(1) }}<span class="kpi-unit">%</span></div>
              <div class="kpi-bar"><div class="kpi-bar-fill accent" [style.width.%]="clamp100(cur.cpu.systemPercent)"></div></div>
              <div class="kpi-meta">
                <span>JSlimServer: <strong>{{ cur.cpu.processPercent.toFixed(1) }}%</strong></span>
                <span>Load: <strong>{{ cur.cpu.load1.toFixed(2) }}</strong> / {{ cur.cpu.load5.toFixed(2) }} / {{ cur.cpu.load15.toFixed(2) }}</span>
              </div>
            </article>

            <article class="kpi-card">
              <div class="kpi-head">
                <span class="kpi-label">{{ 'monitor.kpi-memory' | t }}</span>
                <span class="kpi-tag">{{ memoryPercent(cur).toFixed(0) }}%</span>
              </div>
              <div class="kpi-value">{{ formatBytes(cur.memory.systemUsedBytes) }}<span class="kpi-unit"> / {{ formatBytes(cur.memory.systemTotalBytes) }}</span></div>
              <div class="kpi-bar"><div class="kpi-bar-fill secondary" [style.width.%]="memoryPercent(cur)"></div></div>
              <div class="kpi-meta">
                <span>JVM Heap: <strong>{{ formatBytes(cur.memory.heapUsedBytes) }}</strong> / {{ formatBytes(cur.memory.heapMaxBytes) }}</span>
                <span>{{ 'monitor.threads' | t }}: <strong>{{ cur.memory.threadCount }}</strong></span>
              </div>
            </article>

            <article class="kpi-card">
              <div class="kpi-head">
                <span class="kpi-label">{{ 'monitor.kpi-io' | t }}</span>
                @if (!store.host()?.linuxMetrics) {
                  <span class="kpi-tag">JVM</span>
                }
              </div>
              <div class="kpi-value">{{ formatRate(cur.io.diskReadBps + cur.io.diskWriteBps) }}</div>
              <div class="kpi-meta">
                <span>{{ 'monitor.disk-rw' | t }}: <strong>{{ formatRate(cur.io.diskReadBps) }}</strong> / <strong>{{ formatRate(cur.io.diskWriteBps) }}</strong></span>
                <span>{{ 'monitor.net-rxtx' | t }}: <strong>{{ formatRate(cur.io.netRxBps) }}</strong> / <strong>{{ formatRate(cur.io.netTxBps) }}</strong></span>
              </div>
            </article>

            <article class="kpi-card">
              <div class="kpi-head">
                <span class="kpi-label">{{ 'monitor.kpi-storage' | t }}</span>
              </div>
              @if (store.storage(); as st) {
                <div class="kpi-value">{{ formatBytes(st.databaseBytes) }}</div>
                <div class="kpi-meta">
                  @if (st.mounts.length) {
                    <span>{{ mountLabel(st.mounts[0]) }}: <strong>{{ formatBytes(st.mounts[0].totalBytes) }}</strong> {{ 'monitor.in-total' | t }}</span>
                    <span>{{ mountLabel(st.mounts[0]) }}: <strong>{{ formatBytes(st.mounts[0].freeBytes) }}</strong> {{ 'monitor.free' | t }}</span>
                  }
                </div>
              }
            </article>
          </section>

          <!-- Live ECharts Grid -->
          <section class="charts-grid">
            <article class="chart-card">
              <div class="chart-head">
                <h3>{{ 'monitor.chart-cpu' | t }}</h3>
                <span class="chart-sub">
                  {{ 'monitor.system' | t }} {{ cur.cpu.systemPercent.toFixed(1) }}% · JSlimServer {{ cur.cpu.processPercent.toFixed(1) }}%
                </span>
              </div>
              <app-echart [option]="cpuChartOption()" [height]="215" />
            </article>

            <article class="chart-card">
              <div class="chart-head">
                <h3>{{ 'monitor.chart-memory' | t }}</h3>
                <span class="chart-sub">
                  RAM {{ formatBytes(cur.memory.systemUsedBytes) }} · Heap {{ formatBytes(cur.memory.heapUsedBytes) }}
                </span>
              </div>
              <app-echart [option]="memoryChartOption()" [height]="215" />
            </article>

            <article class="chart-card">
              <div class="chart-head">
                <h3>{{ 'monitor.chart-disk-io' | t }}</h3>
                <span class="chart-sub">
                  {{ 'monitor.read' | t }} {{ formatRate(cur.io.diskReadBps) }} · {{ 'monitor.write' | t }} {{ formatRate(cur.io.diskWriteBps) }}
                </span>
              </div>
              <app-echart [option]="diskIoChartOption()" [height]="215" />
            </article>

            <article class="chart-card">
              <div class="chart-head">
                <h3>{{ 'monitor.chart-net-io' | t }}</h3>
                <span class="chart-sub">
                  RX {{ formatRate(cur.io.netRxBps) }} · TX {{ formatRate(cur.io.netTxBps) }}
                </span>
              </div>
              <app-echart [option]="netIoChartOption()" [height]="215" />
            </article>
          </section>

          <!-- JSlimServer Process Table -->
          <section class="panel-card">
            <div class="panel-head">
              <div>
                <h3>{{ 'monitor.processes-title' | t }}</h3>
                <p class="panel-desc">{{ 'monitor.processes-desc' | t }}</p>
              </div>
              <span class="kpi-tag">{{ 'monitor.process-count' | t: { p0: store.processTotals().count } }}</span>
            </div>

            <div class="proc-table-wrap">
              <table class="proc-table">
                <colgroup>
                  <col>
                  <col style="width: 136px">
                  <col style="width: 76px">
                  <col style="width: 126px">
                  <col style="width: 98px">
                  <col style="width: 190px">
                  <col style="width: 82px">
                  <col style="width: 88px">
                </colgroup>
                <thead>
                  <tr>
                    <th>{{ 'monitor.col-process' | t }}</th>
                    <th>{{ 'monitor.col-role' | t }}</th>
                    <th class="num">PID</th>
                    <th class="num">CPU</th>
                    <th class="num">{{ 'monitor.col-memory' | t }}</th>
                    <th class="num">{{ 'monitor.col-io' | t }}</th>
                    <th class="num">{{ 'monitor.col-threads' | t }}</th>
                    <th class="num">{{ 'monitor.col-uptime' | t }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (proc of store.processes(); track proc.pid) {
                    <tr [class.server-row]="proc.role === 'server'">
                      <td>
                        <div class="proc-name">{{ proc.name }}</div>
                        @if (proc.detail) {
                          <div class="proc-detail">{{ proc.detail }}</div>
                        }
                      </td>
                      <td>
                        <span class="role-badge" [attr.data-role]="proc.role">{{ roleLabel(proc.role) }}</span>
                      </td>
                      <td class="num mono">{{ proc.pid }}</td>
                      <td class="num">
                        <div class="cpu-cell">
                          <span class="mono">{{ proc.cpuPercent.toFixed(1) }}%</span>
                          <div class="mini-bar"><div class="mini-bar-fill" [style.width.%]="clamp100(proc.cpuPercent)"></div></div>
                        </div>
                      </td>
                      <td class="num mono">{{ proc.memoryBytes > 0 ? formatBytes(proc.memoryBytes) : '—' }}</td>
                      <td class="num mono">{{ formatProcIo(proc.ioReadBps, proc.ioWriteBps) }}</td>
                      <td class="num mono">{{ proc.threads > 0 ? proc.threads : '—' }}</td>
                      <td class="num mono">{{ formatUptime(proc.uptimeSeconds) }}</td>
                    </tr>
                  }
                </tbody>
                @if (store.processes().length > 1) {
                  <tfoot>
                    <tr>
                      <td colspan="3"><strong>{{ 'monitor.total' | t }}</strong></td>
                      <td class="num mono"><strong>{{ store.processTotals().cpuPercent.toFixed(1) }}%</strong></td>
                      <td class="num mono"><strong>{{ formatBytes(store.processTotals().memoryBytes) }}</strong></td>
                      <td class="num mono"><strong>{{ formatProcIo(store.processTotals().ioReadBps, store.processTotals().ioWriteBps) }}</strong></td>
                      <td class="num mono"><strong>{{ store.processTotals().threads }}</strong></td>
                      <td></td>
                    </tr>
                  </tfoot>
                }
              </table>
            </div>
          </section>

          <!-- Mounted Storage Volumes -->
          @if (store.storage()?.mounts?.length) {
            <section class="panel-card">
              <div class="panel-head">
                <h3>{{ 'monitor.storage-title' | t }}</h3>
              </div>
              <div class="mounts-grid">
                @for (m of store.storage()!.mounts; track m.path) {
                  <div class="mount-item">
                    <div class="mount-head">
                      <span class="mount-label">{{ mountLabel(m) }}</span>
                      <span class="mono mount-size">{{ formatBytes(m.freeBytes) }} {{ 'monitor.free' | t }} / {{ formatBytes(m.totalBytes) }}</span>
                    </div>
                    <div class="kpi-bar">
                      <div class="kpi-bar-fill success" [style.width.%]="mountUsedPercent(m)"></div>
                    </div>
                    <div class="mount-path mono">{{ m.path }}</div>
                  </div>
                }
              </div>
            </section>
          }
        }
      </div>
    </div>
  `
})
export class MonitorViewComponent implements OnInit {
  readonly store = inject(MonitorStore);
  private readonly ui = inject(UiStore);
  private readonly i18n = inject(I18nService);

  readonly ranges: MonitorRangeMinutes[] = [5, 15, 60];

  private readonly palette = computed<ChartPalette>(() =>
    this.ui.theme() === 'light' ? LIGHT_PALETTE : DARK_PALETTE
  );

  readonly cpuChartOption = computed<EChartsCoreOption>(() => {
    const samples = this.store.visibleHistory();
    const p = this.palette();
    const labels = samples.map(s => formatTime(s.timestampMs));
    const withTemp = this.store.hasTemperature();

    const yAxis: Record<string, unknown>[] = [
      {
        type: 'value',
        min: 0,
        max: 100,
        axisLabel: { color: p.muted, formatter: '{value}%' },
        splitLine: { lineStyle: { color: p.grid } }
      }
    ];

    const series: Record<string, unknown>[] = [
      lineSeries(this.i18n.t('monitor.system'), samples.map(s => s.cpu.systemPercent), p.accent, true),
      lineSeries('JSlimServer', samples.map(s => s.cpu.processPercent), p.secondary, true)
    ];

    if (this.store.host()?.linuxMetrics) {
      series.push({
        ...lineSeries('I/O Wait', samples.map(s => s.cpu.iowaitPercent), p.warning, false),
        lineStyle: { width: 1.5, type: 'dashed', color: p.warning }
      });
    }

    if (withTemp) {
      yAxis.push({
        type: 'value',
        min: 20,
        max: 90,
        axisLabel: { color: p.danger, formatter: '{value}°C' },
        splitLine: { show: false }
      });
      series.push({
        ...lineSeries(this.i18n.t('monitor.temp'), samples.map(s => s.cpu.temperatureCelsius), p.danger, false),
        yAxisIndex: 1,
        lineStyle: { width: 1.8, color: p.danger }
      });
    }

    return baseChartOption(p, labels, yAxis, series);
  });

  readonly memoryChartOption = computed<EChartsCoreOption>(() => {
    const samples = this.store.visibleHistory();
    const p = this.palette();
    const labels = samples.map(s => formatTime(s.timestampMs));
    const toMb = (b: number) => Math.round((b / (1024 * 1024)) * 10) / 10;

    return baseChartOption(
      p,
      labels,
      [
        {
          type: 'value',
          min: 0,
          axisLabel: { color: p.muted, formatter: '{value} MB' },
          splitLine: { lineStyle: { color: p.grid } }
        }
      ],
      [
        lineSeries(this.i18n.t('monitor.system-ram'), samples.map(s => toMb(s.memory.systemUsedBytes)), p.accent, true),
        lineSeries('JVM Heap', samples.map(s => toMb(s.memory.heapUsedBytes)), p.secondary, true),
        {
          ...lineSeries(this.i18n.t('monitor.heap-committed'), samples.map(s => toMb(s.memory.heapCommittedBytes)), p.success, false),
          lineStyle: { width: 1.5, type: 'dashed', color: p.success }
        }
      ]
    );
  });

  readonly diskIoChartOption = computed<EChartsCoreOption>(() => {
    const samples = this.store.visibleHistory();
    const p = this.palette();
    const labels = samples.map(s => formatTime(s.timestampMs));
    const toKb = (b: number) => Math.round((b / 1024) * 10) / 10;

    return baseChartOption(
      p,
      labels,
      [
        {
          type: 'value',
          min: 0,
          axisLabel: { color: p.muted, formatter: '{value} KB/s' },
          splitLine: { lineStyle: { color: p.grid } }
        }
      ],
      [
        lineSeries(this.i18n.t('monitor.read'), samples.map(s => toKb(s.io.diskReadBps)), p.accent, true),
        lineSeries(this.i18n.t('monitor.write'), samples.map(s => toKb(s.io.diskWriteBps)), p.warning, true),
        {
          ...lineSeries('JSlimServer R/W', samples.map(s => toKb(s.io.processReadBps + s.io.processWriteBps)), p.secondary, false),
          lineStyle: { width: 1.5, type: 'dashed', color: p.secondary }
        }
      ]
    );
  });

  readonly netIoChartOption = computed<EChartsCoreOption>(() => {
    const samples = this.store.visibleHistory();
    const p = this.palette();
    const labels = samples.map(s => formatTime(s.timestampMs));
    const toKb = (b: number) => Math.round((b / 1024) * 10) / 10;

    return baseChartOption(
      p,
      labels,
      [
        {
          type: 'value',
          min: 0,
          axisLabel: { color: p.muted, formatter: '{value} KB/s' },
          splitLine: { lineStyle: { color: p.grid } }
        }
      ],
      [
        lineSeries(this.i18n.t('monitor.net-in'), samples.map(s => toKb(s.io.netRxBps)), p.success, true),
        lineSeries(this.i18n.t('monitor.net-out'), samples.map(s => toKb(s.io.netTxBps)), p.accent, true)
      ]
    );
  });

  ngOnInit(): void {
    void this.store.start();
  }

  clamp100(value: number): number {
    return Math.max(0, Math.min(100, value));
  }

  memoryPercent(sample: MetricsSample): number {
    if (sample.memory.systemTotalBytes <= 0) return 0;
    return this.clamp100((sample.memory.systemUsedBytes / sample.memory.systemTotalBytes) * 100);
  }

  mountUsedPercent(mount: StorageMount): number {
    if (mount.totalBytes <= 0) return 0;
    return this.clamp100(((mount.totalBytes - mount.freeBytes) / mount.totalBytes) * 100);
  }

  mountLabel(mount: StorageMount): string {
    return this.i18n.t(`monitor.mount-${mount.label}`);
  }

  roleLabel(role: string): string {
    return this.i18n.t(`monitor.role-${role}`);
  }

  formatBytes(bytes: number): string {
    if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
    const units = ['B', 'KB', 'MB', 'GB', 'TB'];
    let idx = 0;
    let val = bytes;
    while (val >= 1024 && idx < units.length - 1) {
      val /= 1024;
      idx++;
    }
    return `${val >= 100 || idx === 0 ? val.toFixed(0) : val.toFixed(1)} ${units[idx]}`;
  }

  formatRate(bps: number): string {
    return `${this.formatBytes(bps)}/s`;
  }

  formatProcIo(readBps: number, writeBps: number): string {
    if (readBps <= 0 && writeBps <= 0) return '—';
    return `${this.formatRate(readBps)} / ${this.formatRate(writeBps)}`;
  }

  formatUptime(seconds: number): string {
    if (!Number.isFinite(seconds) || seconds <= 0) return '0m';
    const d = Math.floor(seconds / 86400);
    const h = Math.floor((seconds % 86400) / 3600);
    const m = Math.floor((seconds % 3600) / 60);
    if (d > 0) return `${d}d ${h}h`;
    if (h > 0) return `${h}h ${m}m`;
    const s = Math.floor(seconds % 60);
    return m > 0 ? `${m}m ${s}s` : `${s}s`;
  }
}

function formatTime(tsMs: number): string {
  const d = new Date(tsMs);
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}:${String(d.getSeconds()).padStart(2, '0')}`;
}

function lineSeries(name: string, data: (number | null)[], color: string, area: boolean): Record<string, unknown> {
  return {
    name,
    type: 'line',
    data,
    showSymbol: false,
    smooth: 0.25,
    itemStyle: { color },
    lineStyle: { width: 2, color },
    ...(area
      ? {
          areaStyle: {
            color: {
              type: 'linear',
              x: 0,
              y: 0,
              x2: 0,
              y2: 1,
              colorStops: [
                { offset: 0, color: `${color}40` },
                { offset: 1, color: `${color}05` }
              ]
            }
          }
        }
      : {})
  };
}

function baseChartOption(
  p: ChartPalette,
  labels: string[],
  yAxis: Record<string, unknown>[],
  series: Record<string, unknown>[]
): EChartsCoreOption {
  return {
    animation: false,
    grid: { top: 34, right: yAxis.length > 1 ? 46 : 16, bottom: 24, left: 54, containLabel: false },
    tooltip: {
      trigger: 'axis',
      backgroundColor: p.tooltipBg,
      borderColor: p.tooltipBorder,
      textStyle: { color: p.text, fontSize: 12 }
    },
    legend: {
      top: 0,
      left: 0,
      textStyle: { color: p.muted, fontSize: 11 },
      itemWidth: 12,
      itemHeight: 8
    },
    xAxis: {
      type: 'category',
      data: labels,
      boundaryGap: false,
      axisLine: { lineStyle: { color: p.grid } },
      axisLabel: { color: p.muted, fontSize: 11, hideOverlap: true }
    },
    yAxis,
    series
  };
}
