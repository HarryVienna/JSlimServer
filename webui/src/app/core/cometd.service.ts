import { Injectable, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { ServerHealth } from './api/server-health.service';

export interface BayeuxMessage<T = unknown> {
  id?: string;
  channel: string;
  clientId?: string;
  successful?: boolean;
  data?: T;
  error?: string;
  advice?: { reconnect?: string; interval?: number; timeout?: number };
}

@Injectable({ providedIn: 'root' })
export class CometdService {
  private http = inject(HttpClient);

  private clientId: string | null = null;
  private msgId = 1;
  private active = false;
  private handlers = new Map<string, (data: unknown) => void>();

  private health = inject(ServerHealth);

  /** Incremented on every successful Bayeux handshake so feature views can re-subscribe after a reconnect. */
  readonly session = signal(0);


  async connect(onHandshake?: () => Promise<void> | void): Promise<void> {
    if (this.active) return;
    this.active = true;

    while (this.active) {
      try {
        // 1. Handshake
        const hsRes = await this.post([
          {
            id: String(this.msgId++),
            channel: '/meta/handshake',
            version: '1.0',
            supportedConnectionTypes: ['long-polling']
          }
        ]);

        const hs = hsRes[0];
        if (!hs?.successful || !hs.clientId) {
          await this.sleep(3000);
          continue;
        }

        this.clientId = hs.clientId;
        this.health.live(true);
        this.session.update(n => n + 1);

        // 2. Initiale Subscriptions registrieren (z. B. serverstatus)
        if (onHandshake) {
          await onHandshake();
        }

        // 3. Long-Polling Loop (/meta/connect)
        await this.longPollLoop();
      } catch {
        this.endSession();
        await this.sleep(3000);
      }
    }
  }

  /**
   * Abonniert einen LMS-Befehl über /slim/subscribe (z. B. serverstatus oder Player-status).
   * subChannel z. B. 'serverstatus' oder 'playerstatus'
   */
  async slimSubscribe<T>(
    subChannel: string,
    playerId: string,
    command: (string | number)[],
    callback: (data: T) => void
  ): Promise<void> {
    if (!this.clientId) return;
    const responseChannel = `/${this.clientId}/slim/${subChannel}`;
    // the subscriber says what its data are (T); the channel carries them as they come
    this.handlers.set(responseChannel, callback as (data: unknown) => void);

    const res = await this.post([
      {
        id: String(this.msgId++),
        channel: '/slim/subscribe',
        clientId: this.clientId,
        data: {
          response: responseChannel,
          request: [playerId, command]
        }
      }
    ]);

    this.dispatchEvents(res);
  }

  /** Cancels a /slim/subscribe channel and drops its local callback. */
  async slimUnsubscribe(subChannel: string): Promise<void> {
    const cid = this.clientId;
    if (!cid) return;
    const responseChannel = `/${cid}/slim/${subChannel}`;
    this.handlers.delete(responseChannel);
    try {
      const res = await this.post([
        {
          id: String(this.msgId++),
          channel: '/slim/unsubscribe',
          clientId: cid,
          data: { unsubscribe: responseChannel }
        }
      ]);
      // Server sendImmediate may piggyback pending events onto the unsubscribe response
      this.dispatchEvents(res);
    } catch {
      // session already closed or reconnecting
    }
  }

  private async longPollLoop(): Promise<void> {
    while (this.active && this.clientId) {
      const messages = await this.post([
        {
          id: String(this.msgId++),
          channel: '/meta/connect',
          clientId: this.clientId,
          connectionType: 'long-polling'
        }
      ]);

      this.dispatchEvents(messages);

      const metaConnect = messages.find(m => m.channel === '/meta/connect');
      if (metaConnect && metaConnect.successful === false) {
        if (metaConnect.advice?.reconnect === 'handshake') {
          this.endSession();
          return; // Zurück in die äußere Schleife -> neuer Handshake
        }
      }
    }
  }

  /**
   * The session is over: its clientId and the channels of its subscriptions are gone with it — nothing goes out with
   * them until the next handshake, whose subscriptions start anew
   */
  private endSession(): void {
    this.clientId = null;
    this.handlers.clear();
    this.health.live(false);
  }

  private dispatchEvents(messages: BayeuxMessage[]): void {
    for (const msg of messages) {
      if (msg.data !== undefined && msg.channel) {
        const handler = this.handlers.get(msg.channel);
        if (handler) {
          handler(msg.data);
        }
      }
    }
  }

  private post(body: object[]): Promise<BayeuxMessage[]> {
    return firstValueFrom(this.http.post<BayeuxMessage[]>('/cometd', body));
  }

  private sleep(ms: number): Promise<void> {
    return new Promise(resolve => setTimeout(resolve, ms));
  }
}
