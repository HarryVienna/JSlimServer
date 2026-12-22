import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { LmsApiService } from '../../core/api/lms-api.service';
import { CometdService } from '../../core/cometd.service';
import { MonitorSnapshotPayload } from './monitor.models';
import { MonitorViewComponent } from './monitor-view.component';

/** Server Monitor view: initial history load, live Cometd updates, timeframe switch, process table and clean unsubscribe. */
describe('MonitorViewComponent & MonitorStore', () => {
  const initialPayload: MonitorSnapshotPayload = {
    host: {
      hostname: 'LyrionServer',
      osName: 'Linux',
      osArch: 'aarch64',
      cpuCores: 4,
      javaVersion: '25.0.4',
      uptimeSeconds: 7260,
      linuxMetrics: true
    },
    current: {
      timestampMs: 1_700_000_900_000,
      cpu: { systemPercent: 18.5, processPercent: 4.2, iowaitPercent: 1.1, load1: 0.31, load5: 0.25, load15: 0.19, temperatureCelsius: 51.2 },
      memory: { systemUsedBytes: 1_200_000_000, systemTotalBytes: 4_000_000_000, heapUsedBytes: 160_000_000, heapCommittedBytes: 256_000_000, heapMaxBytes: 1_000_000_000, nonHeapUsedBytes: 48_000_000, threadCount: 38, gcCount: 12, gcTimeMs: 42 },
      io: { diskReadBps: 12_000, diskWriteBps: 4_000, netRxBps: 8_000, netTxBps: 96_000, processReadBps: 2_000, processWriteBps: 1_000 }
    },
    history: [
      {
        timestampMs: 1_700_000_000_000,
        cpu: { systemPercent: 10.0, processPercent: 2.0, iowaitPercent: 0.5, load1: 0.2, load5: 0.2, load15: 0.2, temperatureCelsius: 49.0 },
        memory: { systemUsedBytes: 1_100_000_000, systemTotalBytes: 4_000_000_000, heapUsedBytes: 150_000_000, heapCommittedBytes: 256_000_000, heapMaxBytes: 1_000_000_000, nonHeapUsedBytes: 48_000_000, threadCount: 35, gcCount: 10, gcTimeMs: 38 },
        io: { diskReadBps: 1_000, diskWriteBps: 500, netRxBps: 2_000, netTxBps: 40_000, processReadBps: 500, processWriteBps: 200 }
      },
      {
        timestampMs: 1_700_000_900_000,
        cpu: { systemPercent: 18.5, processPercent: 4.2, iowaitPercent: 1.1, load1: 0.31, load5: 0.25, load15: 0.19, temperatureCelsius: 51.2 },
        memory: { systemUsedBytes: 1_200_000_000, systemTotalBytes: 4_000_000_000, heapUsedBytes: 160_000_000, heapCommittedBytes: 256_000_000, heapMaxBytes: 1_000_000_000, nonHeapUsedBytes: 48_000_000, threadCount: 38, gcCount: 12, gcTimeMs: 42 },
        io: { diskReadBps: 12_000, diskWriteBps: 4_000, netRxBps: 8_000, netTxBps: 96_000, processReadBps: 2_000, processWriteBps: 1_000 }
      }
    ],
    processes: [
      { pid: 1000, parentPid: 1, role: 'server', name: 'JSlimServer', detail: 'Java 25', cpuPercent: 4.2, memoryBytes: 256_000_000, ioReadBps: 2_000, ioWriteBps: 1_000, threads: 38, uptimeSeconds: 7260 },
      { pid: 1010, parentPid: 1000, role: 'spotify', name: 'soloist', detail: 'Boom', cpuPercent: 1.3, memoryBytes: 42_000_000, ioReadBps: 0, ioWriteBps: 0, threads: 8, uptimeSeconds: 3600 }
    ],
    storage: {
      databaseBytes: 12_000_000,
      mounts: [{ label: 'music', path: '/mnt/music', freeBytes: 500_000_000_000, totalBytes: 1_000_000_000_000 }]
    },
    sampleIntervalSeconds: 2,
    historyMinutes: 60
  };

  it('loads history, renders KPIs and processes, applies live Cometd pushes and unsubscribes on destroy', async () => {
    let subscribedCallback: ((payload: MonitorSnapshotPayload) => void) | null = null;
    const unsubscribed: string[] = [];

    const mockApi = {
      request: () => of(initialPayload)
    };
    const mockCometd = {
      session: signal(1),
      connect: async () => {},
      slimSubscribe: async (_ch: string, _pid: string, _cmd: unknown[], cb: (p: MonitorSnapshotPayload) => void) => {
        subscribedCallback = cb;
      },
      slimUnsubscribe: async (ch: string) => {
        unsubscribed.push(ch);
      }
    };

    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: LmsApiService, useValue: mockApi },
        { provide: CometdService, useValue: mockCometd }
      ]
    });

    const fixture = TestBed.createComponent(MonitorViewComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    const store = fixture.componentInstance.store;
    expect(store.status()).toBe('ready');
    expect(store.processes().length).toBe(2);
    expect(store.processTotals().cpuPercent).toBe(5.5);

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('LyrionServer');
    expect(text).toContain('51.2 °C');
    expect(text).toContain('JSlimServer');
    expect(text).toContain('soloist');
    expect(text).toContain('Boom');

    // Timeframe filtering: 5 min drops the 15-min-old sample
    store.rangeMinutes.set(5);
    expect(store.visibleHistory().length).toBe(1);
    store.rangeMinutes.set(60);
    expect(store.visibleHistory().length).toBe(2);

    // Live Cometd push appends new sample and updates processes
    expect(subscribedCallback).not.toBeNull();
    subscribedCallback!({
      ...initialPayload,
      current: {
        ...initialPayload.current!,
        timestampMs: 1_700_000_902_000,
        cpu: { ...initialPayload.current!.cpu, systemPercent: 27.4 }
      },
      history: undefined
    });
    expect(store.live()).toBe(true);
    expect(store.history().length).toBe(3);
    expect(store.current()?.cpu.systemPercent).toBe(27.4);

    // Leaving the view unsubscribes from Cometd cleanly
    fixture.destroy();
    expect(unsubscribed).toEqual(['monitor']);
  });
});
