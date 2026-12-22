import { Injectable, computed, signal } from '@angular/core';

/**
 * Whether the server can be reached: a request that gets no answer (network, server down: status 0, 502-504)
 * marks it unreachable, any answer reachable again. Cometd reports its own connection; the banner shows the loss of
 * either — of Cometd only after it was once connected, so the start is not a loss.
 */
@Injectable({ providedIn: 'root' })
export class ServerHealth {
  /** the last JSON-RPC request got an answer */
  readonly rpcReachable = signal(true);
  /** Cometd as CometdService reports it */
  readonly liveConnected = signal(false);
  private readonly liveOnce = signal(false);

  readonly offline = computed(() => !this.rpcReachable() || (this.liveOnce() && !this.liveConnected()));

  answered(): void {
    this.rpcReachable.set(true);
  }

  /** an HTTP status that means no server behind it */
  failed(status: number): boolean {
    const unreachable = status === 0 || status === 502 || status === 503 || status === 504;
    if (unreachable) this.rpcReachable.set(false);
    return unreachable;
  }

  live(connected: boolean): void {
    this.liveConnected.set(connected);
    if (connected) {
      this.liveOnce.set(true);
      this.rpcReachable.set(true);
    }
  }
}
