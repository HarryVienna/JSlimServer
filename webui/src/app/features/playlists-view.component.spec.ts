import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { CometdService } from '../core/cometd.service';
import { PlaylistsViewComponent } from './playlists-view.component';

class CometdStandIn {
  connect(): Promise<void> {
    return Promise.resolve();
  }

  slimSubscribe(): Promise<void> {
    return Promise.resolve();
  }
}

/** the answers have reached the resource and the effects have run */
async function settled(): Promise<void> {
  TestBed.tick();
  await new Promise(resolve => setTimeout(resolve, 0));
  TestBed.tick();
}

describe('PlaylistsViewComponent', () => {
  it('a song twice in a playlist, read again in another order: each row its own (no duplicate keys)', async () => {
    const warnings = vi.spyOn(console, 'warn').mockImplementation(() => {});
    const errors = vi.spyOn(console, 'error').mockImplementation(() => {});
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: CometdService, useClass: CometdStandIn },
        { provide: ActivatedRoute, useValue: { paramMap: new BehaviorSubject(convertToParamMap({ id: '5' })) } }
      ]
    });
    const http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(PlaylistsViewComponent);
    fixture.detectChanges();
    await settled();

    const answer = async (loop: Array<{ id: number; title: string }>) => {
      const [tracks] = http.match(r => (r.body as { params: [string, unknown[]] }).params[1][1] === 'tracks');
      tracks.flush({ result: { __playlistTitle: 'Mix', playlisttracks_loop: loop } });
      await settled();
      fixture.detectChanges();
    };
    const titles = () => [...(fixture.nativeElement as HTMLElement).querySelectorAll('.track-row .t-title')]
      .map(row => row.textContent);

    await answer([{ id: 7, title: 'Song' }, { id: 8, title: 'Other' }, { id: 7, title: 'Song' }]);
    expect(titles()).toEqual(['Song', 'Other', 'Song']);

    fixture.componentInstance.lib.playlist.reload();
    await settled();
    await answer([{ id: 8, title: 'Other' }, { id: 7, title: 'Song' }, { id: 7, title: 'Song' }]);
    expect(titles()).toEqual(['Other', 'Song', 'Song']);
    const said = [...warnings.mock.calls, ...errors.mock.calls].map(call => String(call[0]));
    expect(said.filter(text => text.includes('NG0955'))).toEqual([]);
    warnings.mockRestore();
    errors.mockRestore();
  });
});
