import { Component, inject } from '@angular/core';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { UiStore } from '../core/store/ui.store';
import { PlayerStore } from '../core/store/player.store';
import { LibraryStore } from '../core/store/library.store';
import { CoverStylePipe, DurationPipe } from '../core/ui/format.pipes';

@Component({
  selector: 'app-queue-drawer',
  styleUrl: './queue-drawer.component.scss',
  imports: [TPipe, IconComponent, CoverStylePipe, DurationPipe],
  host: { style: 'display: contents' },
  template: `
    @if (ui.queueOpen()) {
      <aside class="queue-panel">
        <div class="queue-header">
          <div>
            <h3>{{ 'queue-drawer.warteschlange' | t }}</h3>
            <span class="queue-sub">{{ 'queue-drawer.titel' | t: { p0: player.activePlayer().name, p1: player.activeQueue().length } }}</span>
          </div>
          <div class="queue-header-btns">
            <button class="icon-btn-sm" (click)="ui.openSaveQueueModal()" [title]="'queue-drawer.als-playlist-speichern' | t" [attr.aria-label]="'queue-drawer.als-playlist-speichern' | t"><app-icon name="save" /></button>
            <button class="icon-btn-sm" (click)="player.clearQueue()" [title]="'queue-drawer.warteschlange-leeren' | t" [attr.aria-label]="'queue-drawer.warteschlange-leeren' | t"><app-icon name="delete" /></button>
            <button class="icon-btn-sm mobile-only" [title]="'queue-drawer.schliessen' | t" [attr.aria-label]="'queue-drawer.schliessen' | t" (click)="ui.queueOpen.set(false)"><app-icon name="close" /></button>
          </div>
        </div>

        <div class="queue-list">
          <!-- by position: the id is the track's, and the same track may be in the queue twice -->
          @for (item of player.activeQueue(); track $index; let i = $index) {
            <div
              class="queue-item"
              [class.playing]="i === player.activePlayer().currentTrackIndex"
              (click)="player.jumpToQueueIndex(i)">
              <div
                class="q-cover"
                [style.background]="(item | coverStyle)">
                @if (i === player.activePlayer().currentTrackIndex && player.activePlayer().mode === 'play') {
                  <span><app-icon name="play" /></span>
                } @else if (!item.coverUrl) {
                  <span class="q-idx">{{ i + 1 }}</span>
                }
              </div>
              <div class="q-meta">
                <div class="q-title">{{ item.title }}</div>
                <div class="q-artist">{{ item.artist }}</div>
              </div>
              <span class="q-dur">{{ (item.duration | duration) }}</span>
              <!-- the first and the last title keep the place of the arrow they lack, so the durations stay in line -->
              <button class="q-del" [disabled]="i === 0" (click)="$event.stopPropagation(); player.moveQueueItem(i, i - 1)" [title]="'queue-drawer.nach-oben-verschieben' | t" [attr.aria-label]="'queue-drawer.nach-oben-verschieben' | t"><app-icon name="arrow-up" /></button>
              <button class="q-del" [disabled]="i === player.activeQueue().length - 1" (click)="$event.stopPropagation(); player.moveQueueItem(i, i + 1)" [title]="'queue-drawer.nach-unten-verschieben' | t" [attr.aria-label]="'queue-drawer.nach-unten-verschieben' | t"><app-icon name="arrow-down" /></button>
              <button class="q-del" (click)="$event.stopPropagation(); player.removeFromQueue(i)" [title]="'queue-drawer.aus-queue-entfernen' | t" [attr.aria-label]="'queue-drawer.aus-queue-entfernen' | t"><app-icon name="close" /></button>
            </div>
          } @empty {
            <div class="queue-empty">
              <p>{{ 'queue-drawer.die-warteschlange-ist-leer' | t }}</p>
              <button class="btn-secondary-sm" (click)="lib.playAlbum(lib.albums()[0], 'load')">{{ 'queue-drawer.album-laden' | t }}</button>
            </div>
          }
        </div>
      </aside>
    }
  `
})
export class QueueDrawerComponent {
  readonly player = inject(PlayerStore);
  readonly lib = inject(LibraryStore);
  readonly ui = inject(UiStore);
}
