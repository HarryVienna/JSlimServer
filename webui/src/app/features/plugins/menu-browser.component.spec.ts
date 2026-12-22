import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { CometdService } from '../../core/cometd.service';
import { MenuLevel, PluginsStore } from '../../core/store/plugins.store';
import { MenuBrowserComponent } from './menu-browser.component';

class CometdStandIn {
  connect(): Promise<void> {
    return Promise.resolve();
  }

  slimSubscribe(): Promise<void> {
    return Promise.resolve();
  }
}

/** a level the server answers later, when the test says so */
function later(): { promise: Promise<MenuLevel>; give: (title: string) => void; fail: () => void } {
  let give!: (title: string) => void;
  let fail!: () => void;
  const promise = new Promise<MenuLevel>((resolve, reject) => {
    give = title => resolve({ title, entries: [], count: 0 });
    fail = () => reject(new Error('gone'));
  });
  return { promise, give, fail };
}

/** the answers have reached the resource and the effects have run */
async function settled(): Promise<void> {
  await new Promise(resolve => setTimeout(resolve, 0));
  TestBed.tick();
}

describe('MenuBrowserComponent', () => {
  it('only the answer of the last search is shown: an earlier one that comes late changes nothing', async () => {
    const params = new BehaviorSubject(convertToParamMap({ tag: 'radiobrowser' }));
    const query = new BehaviorSubject(convertToParamMap({ item: 'search', search: 'jazz' }));
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: CometdService, useClass: CometdStandIn },
        { provide: ActivatedRoute, useValue: { paramMap: params, queryParamMap: query } }
      ]
    });
    const jazz = later();
    const rock = later();
    const browse = vi.spyOn(TestBed.inject(PluginsStore), 'browse')
      .mockReturnValueOnce(jazz.promise)
      .mockReturnValueOnce(rock.promise);

    const browser = TestBed.createComponent(MenuBrowserComponent).componentInstance;
    TestBed.tick();                                             // the search for jazz is asked
    query.next(convertToParamMap({ item: 'search', search: 'rock' }));
    TestBed.tick();                                             // then the one for rock
    expect(browse.mock.calls).toEqual([['radiobrowser', 'search', 'jazz'], ['radiobrowser', 'search', 'rock']]);

    rock.give('rock');
    await settled();
    expect(browser.level()?.title).toBe('rock');
    expect(browser.status()).toBe('ready');

    jazz.fail();
    await settled();
    expect(browser.level()?.title).toBe('rock');
    expect(browser.status()).toBe('ready');
  });
});
