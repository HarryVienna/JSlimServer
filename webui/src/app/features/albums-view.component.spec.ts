import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { CometdService } from '../core/cometd.service';
import { AlbumsViewComponent } from './albums-view.component';

class CometdStandIn {
  connect(): Promise<void> {
    return Promise.resolve();
  }

  slimSubscribe(): Promise<void> {
    return Promise.resolve();
  }
}

/** the page has no layout in the test: the lists measure nothing */
class ResizeObserverStandIn {
  observe(): void {}
  disconnect(): void {}
}

describe('AlbumsViewComponent', () => {
  beforeEach(() => vi.stubGlobal('ResizeObserver', ResizeObserverStandIn));
  afterEach(() => vi.unstubAllGlobals());

  it('opened with a genre and a year: both are chosen once their lists come, after the albums', () => {
    const query = new BehaviorSubject(convertToParamMap({ genre: '12', year: '1999' }));
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: CometdService, useClass: CometdStandIn },
        { provide: ActivatedRoute, useValue: { queryParamMap: query, snapshot: { queryParamMap: query.value } } }
      ]
    });
    const http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(AlbumsViewComponent);
    fixture.detectChanges();
    const answer = (word: string, result: unknown) => {
      const [req] = http.match(r => (r.body as { params: [string, unknown[]] }).params[1][0] === word);
      req.flush({ result });
      fixture.detectChanges();
    };

    answer('albums', { albums_loop: [] });
    answer('genres', { genres_loop: [{ id: 11, genre: 'Rock' }, { id: 12, genre: 'Jazz' }] });
    answer('years', { years_loop: [{ year: 2001 }, { year: 1999 }] });

    const page = fixture.nativeElement as HTMLElement;
    expect(page.querySelector<HTMLSelectElement>('#filter-genre-select')!.value).toBe('12');
    expect(page.querySelector<HTMLSelectElement>('#filter-year-select')!.value).toBe('1999');
  });
});
