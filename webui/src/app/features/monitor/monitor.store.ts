import { DestroyRef, Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { LmsApiService } from '../../core/api/lms-api.service';
import { CometdService } from '../../core/cometd.service';
import {
  HostInfo,
  MetricsSample,
  MonitorSnapshotPayload,
  ProcessInfo,
  StorageSnapshot
} from './monitor.models';

export type MonitorRangeMinutes = 5 | 15 | 60;

/**
 * View-scoped live store for Server Monitor: fetches initial history once via JSON-RPC and subscribes to 2-second
 * Cometd pushes while the view is open, automatically unsubscribing when the user leaves the view.
 */
@Injectable()
export class MonitorStore {
  private readonly api = inject(LmsApiService);
  private readonly cometd = inject(CometdService);
  private readonly destroyRef = inject(DestroyRef);

  readonly status = signal<'loading' | 'ready' | 'error'>('loading');
  readonly live = signal(false);
  readonly rangeMinutes = signal<MonitorRangeMinutes>(15);
  readonly sampleIntervalSeconds = signal(2);
  readonly historyMinutes = signal(60);

  readonly host = signal<HostInfo | null>(null);
  readonly current = signal<MetricsSample | null>(null);
  readonly history = signal<MetricsSample[]>([]);
  readonly processes = signal<ProcessInfo[]>([]);
  readonly storage = signal<StorageSnapshot | null>(null);

  readonly visibleHistory = computed<MetricsSample[]>(() => {
    const all = this.history();
    if (!all.length) return all;
    const latestTs = all[all.length - 1].timestampMs;
    const cutoff = latestTs - this.rangeMinutes() * 60_000;
    return all.filter(s => s.timestampMs >= cutoff);
  });

  readonly hasTemperature = computed<boolean>(() =>
    this.visibleHistory().some(s => s.cpu.temperatureCelsius !== null && s.cpu.temperatureCelsius !== undefined)
  );

  readonly processTotals = computed(() => {
    const list = this.processes();
    let cpuPercent = 0;
    let memoryBytes = 0;
    let ioReadBps = 0;
    let ioWriteBps = 0;
    let threads = 0;
    for (const p of list) {
      cpuPercent += p.cpuPercent;
      memoryBytes += p.memoryBytes;
      ioReadBps += p.ioReadBps;
      ioWriteBps += p.ioWriteBps;
      threads += p.threads;
    }
    return {
      count: list.length,
      cpuPercent: Math.round(cpuPercent * 10) / 10,
      memoryBytes,
      ioReadBps,
      ioWriteBps,
      threads
    };
  });

  private started = false;
  private disposed = false;

  constructor() {
    effect(() => {
      const session = this.cometd.session();
      untracked(() => {
        if (this.started && !this.disposed && session > 0) {
          void this.subscribeLive();
        }
      });
    });

    this.destroyRef.onDestroy(() => {
      this.disposed = true;
      this.live.set(false);
      if (this.started) {
        void this.cometd.slimUnsubscribe('monitor');
      }
    });
  }

  async start(): Promise<void> {
    if (this.started) return;
    this.started = true;
    await this.loadInitial();
    if (!this.disposed && this.cometd.session() > 0) {
      await this.subscribeLive();
    }
  }

  async reload(): Promise<void> {
    await this.loadInitial();
  }

  private async loadInitial(): Promise<void> {
    try {
      const res = await firstValueFrom(
        this.api.request<MonitorSnapshotPayload>('', ['monitor', 'snapshot', 'history:1'])
      );
      if (this.disposed) return;
      if (!res?.current) {
        this.status.set('error');
        return;
      }
      this.applyPayload(res, true);
      this.status.set('ready');
    } catch {
      if (!this.disposed) this.status.set('error');
    }
  }

  private async subscribeLive(): Promise<void> {
    const interval = Math.max(1, this.sampleIntervalSeconds());
    try {
      await this.cometd.slimSubscribe<MonitorSnapshotPayload>(
        'monitor',
        '',
        ['monitor', 'snapshot', `subscribe:${interval}`],
        payload => {
          if (this.disposed || !payload?.current) return;
          this.live.set(true);
          this.applyPayload(payload, false);
          if (this.status() !== 'ready') this.status.set('ready');
        }
      );
    } catch {
      this.live.set(false);
    }
  }

  private applyPayload(payload: MonitorSnapshotPayload, replaceHistory: boolean): void {
    if (payload.sampleIntervalSeconds) this.sampleIntervalSeconds.set(payload.sampleIntervalSeconds);
    if (payload.historyMinutes) this.historyMinutes.set(payload.historyMinutes);
    if (payload.host) this.host.set(payload.host);
    if (payload.processes) this.processes.set(payload.processes);
    if (payload.storage) this.storage.set(payload.storage);
    if (payload.current) this.current.set(payload.current);

    if (replaceHistory && Array.isArray(payload.history)) {
      this.history.set(payload.history);
      return;
    }

    if (payload.current) {
      const sample = payload.current;
      const maxPoints = Math.max(10, Math.ceil((this.historyMinutes() * 60) / Math.max(1, this.sampleIntervalSeconds())));
      this.history.update(prev => {
        if (prev.length > 0 && prev[prev.length - 1].timestampMs === sample.timestampMs) {
          return prev;
        }
        const next = [...prev, sample];
        return next.length > maxPoints ? next.slice(next.length - maxPoints) : next;
      });
    }
  }
}
