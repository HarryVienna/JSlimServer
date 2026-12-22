import { Injectable, inject } from '@angular/core';
import { I18nService } from '../i18n/i18n.service';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, catchError, map, tap, throwError } from 'rxjs';
import { ServerHealth } from './server-health.service';
import { ToastService } from '../toast.service';
import { AlbumItem, ArtistItem, GenreItem, PlaylistItem, TrackItem } from '../models/lms.models';
import { Texts, mapAlbum, mapArtist, mapGenre, mapPlaylist, mapTrack } from './lms-mappers';
import { RawAlbum, RawArtist, RawGenre, RawPlaylist, RawTrack, TitlesAnswer } from './lms-raw';

/** a command of the LMS: its words and params; a value may be a list (pref mediadirs) */
export type LmsCommand = Array<string | number | string[]>;

export interface JsonRpcResponse<T> {
  id: number;
  method: string;
  params: [string, LmsCommand];
  result: T;
}

@Injectable({ providedIn: 'root' })
export class LmsApiService {
  private i18n = inject(I18nService);
  private http = inject(HttpClient);
  private health = inject(ServerHealth);
  private toast = inject(ToastService);
  private reqId = 1;
  private lastFailureToast = 0;
  private probing = false;

  /** while the server is gone: ask it every 3 s whether it is back (an answer clears the banner, the lists reload) */
  private probe(): void {
    if (this.probing) return;
    this.probing = true;
    setTimeout(() => {
      this.probing = false;
      this.request('', ['serverstatus', 0, 0]).subscribe({ error: () => {} });
    }, 3000);
  }

  /**
   * Executes a typed JSON-RPC slim.request against /jsonrpc.js
   */
  request<T = unknown>(playerId: string, command: LmsCommand): Observable<T> {
    const body = {
      id: this.reqId++,
      method: 'slim.request',
      params: [playerId, command]
    };
    // the server's texts (menus, names of options) in the language of the WebUI, not of the browser: Accept-Language as
    // SqueezePlay sends it (Perl: Slim::Web::JSONRPC handleURI; Java: AcceptLanguage)
    const headers = { 'Accept-Language': this.i18n.language().toUpperCase() };
    return this.http.post<JsonRpcResponse<T>>('/jsonrpc.js', body, { headers }).pipe(
      tap(() => this.health.answered()),
      map(res => res.result),
      catchError((err: unknown) => {
        const status = err instanceof HttpErrorResponse ? err.status : -1;
        // the banner says that the server is gone; any other failure once in a while as a message
        if (this.health.failed(status)) {
          this.probe();
        } else if (Date.now() - this.lastFailureToast > 5000) {
          this.lastFailureToast = Date.now();
          this.toast.show(this.i18n.t('msg.request-failed'));
        }
        return throwError(() => err);
      })
    );
  }

  /** the answers into the models (lms-mappers.ts), with the texts of missing names */
  private readonly texts: Texts = (key, params) => this.i18n.t(key, params);

  mapRawTrack(raw: RawTrack, index = 0): TrackItem {
    return mapTrack(raw, index, this.texts);
  }

  mapRawAlbum(raw: RawAlbum, index = 0): AlbumItem {
    return mapAlbum(raw, index, this.texts);
  }

  mapRawArtist(raw: RawArtist, index = 0): ArtistItem {
    return mapArtist(raw, index, this.texts);
  }

  mapRawGenre(raw: RawGenre, index = 0): GenreItem {
    return mapGenre(raw, index, this.texts);
  }

  mapRawPlaylist(raw: RawPlaylist, index = 0): PlaylistItem {
    return mapPlaylist(raw, index);
  }

  /**
   * Queries detailed track metadata via ['titles', 0, 1, 'track_id:<id>', 'tags:aAcdefgHijIkKlnopqrStTuwyYX']
   */
  getTrackDetails(trackId: number): Observable<TrackItem | null> {
    return this.request<TitlesAnswer>('', [
      'titles',
      0,
      1,
      `track_id:${trackId}`,
      'tags:aAcdefgHijIkKlnopqrStTuwyYX'
    ]).pipe(
      map(res => {
        const raw = res?.titles_loop?.[0];
        return raw ? this.mapRawTrack(raw, 0) : null;
      })
    );
  }
}
