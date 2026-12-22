/** Wire shapes returned by `monitor snapshot [history:1] [subscribe:2]`. */

export interface HostInfo {
  hostname: string;
  osName: string;
  osArch: string;
  cpuCores: number;
  javaVersion: string;
  uptimeSeconds: number;
  linuxMetrics: boolean;
}

export interface CpuSample {
  systemPercent: number;
  processPercent: number;
  iowaitPercent: number;
  load1: number;
  load5: number;
  load15: number;
  temperatureCelsius: number | null;
}

export interface MemorySample {
  systemUsedBytes: number;
  systemTotalBytes: number;
  heapUsedBytes: number;
  heapCommittedBytes: number;
  heapMaxBytes: number;
  nonHeapUsedBytes: number;
  threadCount: number;
  gcCount: number;
  gcTimeMs: number;
}

export interface IoSample {
  diskReadBps: number;
  diskWriteBps: number;
  netRxBps: number;
  netTxBps: number;
  processReadBps: number;
  processWriteBps: number;
}

export interface MetricsSample {
  timestampMs: number;
  cpu: CpuSample;
  memory: MemorySample;
  io: IoSample;
}

export interface StorageMount {
  label: string;
  path: string;
  freeBytes: number;
  totalBytes: number;
}

export interface StorageSnapshot {
  databaseBytes: number;
  mounts: StorageMount[];
}

export interface ProcessInfo {
  pid: number;
  parentPid: number;
  role: string;
  name: string;
  detail: string;
  cpuPercent: number;
  memoryBytes: number;
  ioReadBps: number;
  ioWriteBps: number;
  threads: number;
  uptimeSeconds: number;
}

export interface MonitorSnapshotPayload {
  host?: HostInfo;
  current?: MetricsSample;
  processes?: ProcessInfo[];
  storage?: StorageSnapshot;
  history?: MetricsSample[];
  sampleIntervalSeconds?: number;
  historyMinutes?: number;
}
