import { Component, inject } from '@angular/core';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { UiStore } from '../core/store/ui.store';
import { PlayerStore } from '../core/store/player.store';
import { LibraryStore } from '../core/store/library.store';
import { ToastService } from '../core/toast.service';
import { CoverStylePipe, DurationPipe, FileSizePipe, SampleRatePipe } from '../core/ui/format.pipes';
import { FavoriteButtonComponent } from '../core/ui/favorite-button.component';

@Component({
  selector: 'app-modals',
  styleUrl: './modals.component.scss',
  imports: [TPipe, IconComponent, CoverStylePipe, DurationPipe, FileSizePipe, SampleRatePipe, FavoriteButtonComponent],
  host: { style: 'display: contents' },
  template: `
    <!-- TECHNICAL TRACK DETAILS MODAL (FROM core.format / TrackTags) -->
    @if (ui.inspectedTrack(); as tr) {
      <div class="popover-backdrop dialog-backdrop" (click)="ui.inspectedTrack.set(null)"></div>
      <div class="track-details-modal">
        <div class="td-header">
          <div class="td-cover" [style.background]="(tr | coverStyle)"></div>
          <div class="td-title-block">
            <span class="td-eyebrow">{{ 'modals.titel-informationen-amp-technische-detai' | t }}</span>
            <h3>{{ tr.title }}</h3>
            <p>{{ tr.artist }} — {{ tr.album }}</p>
          </div>
          <button class="icon-btn-sm" [title]="'modals.schliessen' | t" [attr.aria-label]="'modals.schliessen' | t" (click)="ui.inspectedTrack.set(null)"><app-icon name="close" /></button>
        </div>

        <div class="td-grid">
          <div class="td-section">
            <h4>{{ 'modals.metadaten-tags' | t }}</h4>
            <div class="td-row"><span>{{ 'modals.titel' | t }}</span><strong>{{ tr.title }}</strong></div>
            <div class="td-row"><span>{{ 'modals.interpret' | t }}</span><strong>{{ tr.artist }}</strong></div>
            <div class="td-row"><span>{{ 'modals.album' | t }}</span><strong>{{ tr.album }}</strong></div>
            <div class="td-row"><span>{{ 'modals.track-disc' | t }}</span><strong>{{ 'modals.track' | t: { p0: tr.tracknum ?? 1, p1: tr.disc ? ' (' + ('modals.cd' | t) + ' ' + tr.disc + '/' + (tr.disccount ?? 1) + ')' : '' } }}</strong></div>
            <div class="td-row"><span>{{ 'modals.erscheinungsjahr' | t }}</span><strong>{{ tr.year ?? '—' }}</strong></div>
            <div class="td-row"><span>{{ 'modals.genre' | t }}</span><strong>{{ tr.genre ?? '—' }}</strong></div>
            @if (tr.comment) {
              <div class="td-row"><span>{{ 'modals.kommentar' | t }}</span><strong>{{ tr.comment }}</strong></div>
            }
          </div>

          <div class="td-section">
            <h4>{{ 'modals.audio-eigenschaften-core-format' | t }}</h4>
            <div class="td-row"><span>{{ 'modals.format-codec-o' | t }}</span><strong>{{ tr.contentType ?? '—' }}</strong></div>
            <div class="td-row"><span>{{ 'modals.bitrate-r' | t }}</span><strong>{{ tr.bitrate ?? '—' }}</strong></div>
            <div class="td-row"><span>{{ 'modals.abtastrate-t' | t }}</span><strong>{{ (tr.sampleRate | sampleRate) }}</strong></div>
            <div class="td-row"><span>{{ 'modals.bittiefe-i' | t }}</span><strong>{{ tr.sampleSize ? tr.sampleSize + ' bit' : '—' }}</strong></div>
            <div class="td-row"><span>{{ 'modals.dauer-d' | t }}</span><strong>{{ 'modals.sek' | t: { p0: (tr.duration | duration), p1: tr.duration } }}</strong></div>
            <div class="td-row"><span>{{ 'modals.dateigrosse-f' | t }}</span><strong>{{ (tr.fileSize | fileSize) }}</strong></div>
            <div class="td-row"><span>{{ 'modals.replaygain-titel-album' | t }}</span><strong>{{ tr.trackReplayGain ?? '—' }} / {{ tr.albumReplayGain ?? '—' }}</strong></div>
          </div>
        </div>

        <div class="td-filepath">
          <span>{{ 'modals.dateipfad-stream-url-u' | t }}</span>
          <code>{{ tr.url ?? '—' }}</code>
        </div>

        <div class="td-footer">
          <app-favorite-button [url]="tr.url" [title]="tr.title" type="audio" />
          <button class="btn-secondary" (click)="lib.playTrack(tr, 'insert'); ui.inspectedTrack.set(null)"><app-icon name="play-next" class="with-text" />{{ 'modals.als-nachstes-abspielen' | t }}</button>
          <button class="btn-primary" (click)="lib.playTrack(tr, 'load'); ui.inspectedTrack.set(null)"><app-icon name="play" class="with-text" />{{ 'modals.jetzt-abspielen' | t }}</button>
        </div>
      </div>
    }

    <!-- SLEEP TIMER POPOVER -->
    @if (ui.sleepPopoverOpen()) {
      <div class="popover-backdrop" (click)="ui.sleepPopoverOpen.set(false)"></div>
      <div class="floating-modal sleep-modal">
        <div class="modal-head">
          <h3><app-icon name="sleep" class="with-text" />{{ 'modals.sleep-timer' | t: { p0: player.activePlayer().name } }}</h3>
          <button class="icon-btn-sm" [title]="'modals.schliessen' | t" [attr.aria-label]="'modals.schliessen' | t" (click)="ui.sleepPopoverOpen.set(false)"><app-icon name="close" /></button>
        </div>
        <div class="sleep-grid">
          <button (click)="ui.setSleepTimer(15)">{{ 'modals.15-min' | t }}</button>
          <button (click)="ui.setSleepTimer(30)">{{ 'modals.30-min' | t }}</button>
          <button (click)="ui.setSleepTimer(45)">{{ 'modals.45-min' | t }}</button>
          <button (click)="ui.setSleepTimer(60)">{{ 'modals.60-min' | t }}</button>
          <button (click)="ui.setSleepTimer(90)">{{ 'modals.90-min' | t }}</button>
          <button class="off" (click)="ui.setSleepTimer(0)">{{ 'modals.ausschalten' | t }}</button>
        </div>
      </div>
    }

    <!-- SAVE QUEUE AS PLAYLIST MODAL -->
    @if (ui.savePlaylistModalOpen()) {
      <div class="popover-backdrop" (click)="ui.savePlaylistModalOpen.set(false)"></div>
      <div class="floating-modal">
        <div class="modal-head">
          <h3><app-icon name="save" class="with-text" />{{ 'modals.warteschlange-als-playlist-speichern' | t }}</h3>
          <button class="icon-btn-sm" [title]="'modals.schliessen' | t" [attr.aria-label]="'modals.schliessen' | t" (click)="ui.savePlaylistModalOpen.set(false)"><app-icon name="close" /></button>
        </div>
        <div class="form-row" style="margin-bottom: 1rem;">
          <label>{{ 'modals.name-der-playlist-m3u' | t }}</label>
          <input
            type="text"
            [value]="ui.savePlaylistName()"
            (input)="ui.savePlaylistName.set($any($event.target).value)"
            (keydown.enter)="ui.confirmSaveQueue()" />
        </div>
        <div style="display: flex; justify-content: flex-end; gap: 0.5rem;">
          <button class="btn-secondary-sm" (click)="ui.savePlaylistModalOpen.set(false)">{{ 'modals.abbrechen' | t }}</button>
          <button class="btn-primary" (click)="ui.confirmSaveQueue()">{{ 'modals.speichern' | t }}</button>
        </div>
      </div>
    }

    <!-- TOAST FEEDBACK NOTIFICATION -->
    @if (toast.message(); as msg) {
      <div class="toast-banner">{{ msg }}</div>
    }
  `
})
export class ModalsComponent {
  readonly player = inject(PlayerStore);
  readonly lib = inject(LibraryStore);
  readonly ui = inject(UiStore);
  readonly toast = inject(ToastService);
}
