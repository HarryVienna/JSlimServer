import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { BayeuxMessage, CometdService } from './cometd.service';
import { PlayerStore } from './store/player.store';
import { ServerHealth } from './api/server-health.service';

/**
 * The connection to /cometd against a server made up in the test: the handshake, the long poll, its loss and the
 * subscriptions of the player store. The pause before a new handshake runs on fake timers.
 */
describe('CometdService against a made-up server', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    vi.useFakeTimers();
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => vi.useRealTimers());

  /** the awaits of the connection run on */
  async function turn(): Promise<void> {
    await vi.advanceTimersByTimeAsync(0);
  }

  /** the posts to /cometd on their way */
  function posts(): TestRequest[] {
    return http.match('/cometd');
  }

  function sent(req: TestRequest): BayeuxMessage {
    return (req.request.body as BayeuxMessage[])[0];
  }

  /** the one post on its way, on this channel */
  function next(channel: string): TestRequest {
    const all = posts();
    expect(all.map(req => sent(req).channel)).toEqual([channel]);
    return all[0];
  }

  async function handshake(clientId: string): Promise<void> {
    next('/meta/handshake').flush([{ channel: '/meta/handshake', successful: true, clientId }]);
    await turn();
  }

  /** the long poll breaks off: no answer, the connection is lost */
  async function lose(): Promise<void> {
    next('/meta/connect').error(new ProgressEvent('error'), { status: 0 });
    await turn();
  }

  it('the long poll lost: nothing goes out with the old clientId; after the pause a new handshake', async () => {
    const cometd = TestBed.inject(CometdService);
    cometd.connect();
    await turn();
    await handshake('c1');
    await lose();
    expect(TestBed.inject(ServerHealth).liveConnected()).toBe(false);

    cometd.slimSubscribe('serverstatus', '', ['serverstatus', 0, 100], () => {});
    await turn();
    expect(posts().map(req => sent(req).clientId)).toEqual([]);

    await vi.advanceTimersByTimeAsync(3000);
    next('/meta/handshake');
  });

  it('a new session has only its own subscriptions: a push to a channel of the old one reaches nobody', async () => {
    const cometd = TestBed.inject(CometdService);
    const received: unknown[] = [];
    cometd.connect(() => cometd.slimSubscribe('serverstatus', '', ['serverstatus', 0, 100], data => received.push(data)));
    await turn();
    await handshake('c1');
    next('/slim/subscribe').flush([]);
    await turn();
    await lose();
    await vi.advanceTimersByTimeAsync(3000);
    await handshake('c2');
    next('/slim/subscribe').flush([]);
    await turn();

    next('/meta/connect').flush([
      { channel: '/c1/slim/serverstatus', data: 'old' },
      { channel: '/c2/slim/serverstatus', data: 'new' },
      { channel: '/meta/connect', successful: true }
    ]);
    await turn();
    expect(received).toEqual(['new']);
  });

  it('the subscription of a player fails: the next serverstatus asks for it again', async () => {
    TestBed.inject(PlayerStore);
    await turn();
    await handshake('c1');
    const serverstatus = { channel: '/c1/slim/serverstatus', data: { players_loop: [{ playerid: 'aa:bb', name: 'Boom' }] } };
    next('/slim/subscribe').flush([serverstatus]);
    await turn();

    // the long poll is on its way beside the subscription of the player
    const [player, poll] = posts();
    expect(sent(poll).channel).toBe('/meta/connect');
    expect(sent(player).data).toEqual(expect.objectContaining({ request: ['aa:bb', ['status', '-', 1, expect.any(String)]] }));
    player.flush('boom', { status: 500, statusText: 'Server Error' });
    await turn();

    poll.flush([serverstatus, { channel: '/meta/connect', successful: true }]);
    await turn();
    const again = posts().filter(req => sent(req).channel === '/slim/subscribe');
    expect(again.map(req => (sent(req).data as { request: unknown[] }).request[0])).toEqual(['aa:bb']);
  });

  it('slimUnsubscribe dispatches any piggybacked events returned by the server', async () => {
    const cometd = TestBed.inject(CometdService);
    const received: unknown[] = [];
    cometd.connect(() => cometd.slimSubscribe('serverstatus', '', ['serverstatus', 0, 100], data => received.push(data)));
    await turn();
    await handshake('c1');
    next('/slim/subscribe').flush([]);
    await turn();

    const unsub = cometd.slimUnsubscribe('playerstatus/aabb');
    await turn();
    const unsubReq = posts().find(req => sent(req).channel === '/slim/unsubscribe')!;
    unsubReq.flush([
      { channel: '/slim/unsubscribe', successful: true },
      { channel: '/c1/slim/serverstatus', data: { players_loop: [] } }
    ]);
    await unsub;
    expect(received).toEqual([{ players_loop: [] }]);
  });
});
