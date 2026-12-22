import { Component, inject } from '@angular/core';
import { PlaceholderPipe } from '../core/ui/placeholder';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { UiStore } from '../core/store/ui.store';
import { PlayerStore } from '../core/store/player.store';
import { CoverStylePipe, DurationPipe } from '../core/ui/format.pipes';
import { clickRatio } from '../core/ui/click-ratio';

@Component({
  selector: 'app-now-playing-overlay',
  styleUrl: './now-playing-overlay.component.scss',
  imports: [PlaceholderPipe, TPipe, IconComponent, CoverStylePipe, DurationPipe],
  host: { style: 'display: contents' },
  template: `
    @if (ui.nowPlayingExpanded()) {
      <div class="now-playing-overlay">
        <div
          class="np-ambient-bg"
          [style.background]="(player.currentTrack()?.id ?? 0) | placeholder"></div>

        <header class="np-header">
          <!-- on a phone the buttons show their icon only (np-text: the text, np-phone: the icon there) -->
          <button class="np-close-btn" (click)="ui.nowPlayingExpanded.set(false)" [title]="'now-playing-overlay.minimieren' | t" [attr.aria-label]="'now-playing-overlay.minimieren' | t">
            <app-icon name="arrow-down" class="with-text" /><span class="np-text">{{ 'now-playing-overlay.minimieren' | t }}</span>
          </button>
          <div class="np-player-pill">
            <span>{{ 'now-playing-overlay.spielt-auf' | t }} <strong>{{ player.activePlayer().name }}</strong> ({{ player.activePlayer().modelname }})</span>
          </div>
          <div class="np-header-btns">
            <button class="np-close-btn" (click)="ui.openTrackDetails(player.currentTrack())" [title]="'now-playing-overlay.i-technische-details' | t" [attr.aria-label]="'now-playing-overlay.i-technische-details' | t">
              <app-icon name="info" class="np-phone" /><span class="np-text">{{ 'now-playing-overlay.i-technische-details' | t }}</span>
            </button>
            <button class="np-close-btn" (click)="ui.openCurrentAlbum()" [title]="'now-playing-overlay.zum-album' | t" [attr.aria-label]="'now-playing-overlay.zum-album' | t">
              <app-icon name="album" class="np-phone" /><span class="np-text">{{ 'now-playing-overlay.zum-album' | t }}</span><app-icon name="chevron-right" class="after-text np-text" />
            </button>
          </div>
        </header>

        <div class="np-body">
          <div class="np-artwork-col">
            <div
              class="np-big-cover"
              [style.background]="(player.currentTrack() | coverStyle)"></div>
          </div>

          <div class="np-controls-col">
            <h1 class="np-title">{{ player.currentTrack()?.title ?? ('player-bar.kein-titel-geladen' | t) }}</h1>
            <h2 class="np-artist">{{ player.currentTrack()?.artist }}</h2>
            <p class="np-album">{{ player.currentTrack()?.album }}</p>

            <div class="np-scrubber" (click)="player.seekToRatio(clickRatio($event))">
              <div class="np-scrubber-fill" [style.width.%]="player.progressPercent()"></div>
            </div>
            <div class="np-times">
              <span>{{ (player.activePlayer().elapsed | duration) }}</span>
              <span>-{{ (player.activePlayer().duration - player.activePlayer().elapsed | duration) }}</span>
            </div>

            <div class="np-transport">
              <button class="np-btn" [class.active]="player.activePlayer().shuffle > 0" (click)="player.cycleShuffle()" [title]="'now-playing-overlay.zufallswiedergabe' | t">
                <app-icon name="shuffle" />
                @if (player.activePlayer().shuffle === 2) { <span class="mode-sub-badge">{{ 'now-playing-overlay.a' | t }}</span> }
              </button>
              <button class="np-btn" (click)="player.prevTrack()" [title]="'now-playing-overlay.vorheriger-titel' | t" [attr.aria-label]="'now-playing-overlay.vorheriger-titel' | t">
                <app-icon name="previous" />
              </button>
              <button class="np-play-fab" (click)="player.togglePlayPause()" [title]="'now-playing-overlay.play-pause' | t">
                @if (player.activePlayer().mode === 'play') {
                  <app-icon name="pause" />
                } @else {
                  <app-icon name="play" class="play-triangle" />
                }
              </button>
              <button class="np-btn" (click)="player.nextTrack()" [title]="'now-playing-overlay.nachster-titel' | t" [attr.aria-label]="'now-playing-overlay.nachster-titel' | t">
                <app-icon name="next" />
              </button>
              <button class="np-btn" [class.active]="player.activePlayer().repeat > 0" (click)="player.cycleRepeat()" [title]="'now-playing-overlay.wiederholen' | t">
                <app-icon name="repeat" />
                @if (player.activePlayer().repeat === 1) { <span class="mode-sub-badge">1</span> }
              </button>
            </div>

            <div class="np-volume-row">
              <span><app-icon name="volume-low" /></span>
              <input
                type="range"
                min="0"
                max="100"
                [value]="player.activePlayer().volume"
                (input)="player.setVolume(player.activePlayer().playerid, $any($event.target).value)" />
              <span><app-icon name="volume" /> {{ player.activePlayer().volume }}%</span>
            </div>
          </div>
        </div>
      </div>
    }
  `
})
export class NowPlayingOverlayComponent {
  readonly player = inject(PlayerStore);
  readonly ui = inject(UiStore);
  protected readonly clickRatio = clickRatio;
}
