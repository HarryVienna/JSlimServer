import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { CometdService } from '../core/cometd.service';
import { FavoritesStore } from '../core/store/favorites.store';
import { FavoritesViewComponent } from './favorites-view.component';

class CometdStandIn {
  connect(): Promise<void> {
    return Promise.resolve();
  }

  slimSubscribe(): Promise<void> {
    return Promise.resolve();
  }
}

describe('FavoritesViewComponent', () => {
  it('a logo that cannot be loaded is that logo: another station at its place shows its own', () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: CometdService, useClass: CometdStandIn },
        { provide: ActivatedRoute, useValue: { queryParamMap: new BehaviorSubject(convertToParamMap({})) } }
      ]
    });
    const http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(FavoritesViewComponent);
    fixture.detectChanges();
    const answer = (loop: Array<{ id: string; name: string; image: string }>) => {
      const [items] = http.match(r => (r.body as { params: [string, unknown[]] }).params[1][1] === 'items');
      items.flush({ result: { loop_loop: loop.map(f => ({ ...f, url: `http://${f.name}`, isaudio: 1, type: 'audio' })) } });
      fixture.detectChanges();
    };
    const logos = () => [...(fixture.nativeElement as HTMLElement).querySelectorAll<HTMLImageElement>('img.station-logo')]
      .map(img => img.getAttribute('src'));

    answer([{ id: '0', name: 'fm4', image: 'http://logo/fm4.png' }, { id: '1', name: 'oe1', image: 'http://logo/oe1.png' }]);
    (fixture.nativeElement as HTMLElement).querySelector('img.station-logo')!.dispatchEvent(new Event('error'));
    fixture.detectChanges();
    expect(logos()).toEqual(['http://logo/oe1.png']);

    TestBed.inject(FavoritesStore).load();
    answer([{ id: '0', name: 'oe1', image: 'http://logo/oe1.png' }, { id: '1', name: 'fm4', image: 'http://logo/fm4.png' }]);
    expect(logos()).toEqual(['http://logo/oe1.png']);
  });
});
