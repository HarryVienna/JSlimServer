import { Component, inject } from '@angular/core';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent, IconName, iconOfFile } from '../core/ui/icon.component';
import { PluginsStore } from '../core/store/plugins.store';
import { Router } from '@angular/router';
import { UiStore } from '../core/store/ui.store';
import { PlayerStore } from '../core/store/player.store';
import { CoverStylePipe, DurationPipe } from '../core/ui/format.pipes';
import { clickRatio } from '../core/ui/click-ratio';

@Component({
  selector: 'app-player-bar',
  styleUrl: './player-bar.component.scss',
  imports: [TPipe, IconComponent, CoverStylePipe, DurationPipe],
  host: { style: 'display: contents' },
  template: `
    <footer class="player-bar">
      <div class="progress-rail" (click)="player.seekToRatio(clickRatio($event))">
        <div class="progress-fill" [style.width.%]="player.progressPercent()"></div>
      </div>

      <div class="bar-left" (click)="ui.nowPlayingExpanded.set(true)">
        @if (player.currentTrack(); as cur) {
          <div
            class="bar-cover"
            [style.background]="(cur | coverStyle)">
            <span class="expand-hint"><app-icon name="fullscreen" /></span>
          </div>
          <div class="bar-track-info">
            <div class="bar-title">{{ cur.title }}</div>
            <div class="bar-artist">{{ cur.artist }}{{ cur.album ? ' — ' + cur.album : '' }}</div>
          </div>
          <button
            class="ctrl-btn"
            (click)="$event.stopPropagation(); ui.openTrackDetails(cur)"
            [title]="'player-bar.technische-details-zum-laufenden-titel' | t" [attr.aria-label]="'player-bar.technische-details-zum-laufenden-titel' | t">
            <app-icon name="info" />
          </button>
        } @else {
          <div class="bar-track-info">
            <div class="bar-title">{{ 'player-bar.kein-titel-geladen' | t }}</div>
            <div class="bar-artist">{{ player.activePlayer().name }}</div>
          </div>
        }
      </div>

      <div class="bar-center">
        <div class="transport-buttons">
          <button
            class="ctrl-btn"
            [class.active]="player.activePlayer().shuffle > 0"
            (click)="player.cycleShuffle()"
            [title]="'player-bar.zufallswiedergabe-aus-titel-alben' | t">
            <app-icon name="shuffle" />
            @if (player.activePlayer().shuffle === 2) { <span class="mode-sub-badge">{{ 'player-bar.a' | t }}</span> }
          </button>

          <button class="ctrl-btn" (click)="player.prevTrack()" [title]="'player-bar.vorheriger-titel' | t" [attr.aria-label]="'player-bar.vorheriger-titel' | t">
            <app-icon name="previous" />
          </button>

          <button class="play-main-btn" (click)="player.togglePlayPause()" [title]="'player-bar.play-pause' | t">
            @if (player.activePlayer().mode === 'play') {
              <app-icon name="pause" />
            } @else {
              <app-icon name="play" class="play-triangle" />
            }
          </button>

          <button class="ctrl-btn" (click)="player.nextTrack()" [title]="'player-bar.nachster-titel' | t" [attr.aria-label]="'player-bar.nachster-titel' | t">
            <app-icon name="next" />
          </button>

          <button
            class="ctrl-btn"
            [class.active]="player.activePlayer().repeat > 0"
            (click)="player.cycleRepeat()"
            [title]="'player-bar.wiederholen-aus-titel-queue' | t">
            <app-icon name="repeat" />
            @if (player.activePlayer().repeat === 1) { <span class="mode-sub-badge">1</span> }
          </button>
        </div>
        <div class="time-readout">
          <span>{{ (player.activePlayer().elapsed | duration) }}</span>
          <span class="sep">/</span>
          <span>{{ (player.activePlayer().duration | duration) }}</span>
        </div>
      </div>

      <div class="bar-right">
        <button
          class="ctrl-btn"
          [class.active]="player.activePlayer().sleepRemaining > 0"
          (click)="ui.sleepPopoverOpen.set(!ui.sleepPopoverOpen())"
          [title]="'player-bar.sleep-timer' | t" [attr.aria-label]="'player-bar.sleep-timer' | t">
          <app-icon name="sleep" />
        </button>

        <div class="volume-control">
          <button class="ctrl-btn" (click)="player.toggleMute()" [title]="'player-bar.stummschalten' | t">
            @if (player.activePlayer().muted || player.activePlayer().volume === 0) {
              <app-icon name="volume-off" />
            } @else {
              <app-icon name="volume" />
            }
          </button>
          <input
            type="range"
            min="0"
            max="100"
            [value]="player.activePlayer().muted ? 0 : player.activePlayer().volume"
            (input)="player.setVolume(player.activePlayer().playerid, $any($event.target).value)" />
          <span class="vol-label">{{ player.activePlayer().volume }}%</span>
        </div>

        <button
          class="ctrl-btn queue-btn"
          [class.active]="ui.queueOpen()"
          (click)="ui.queueOpen.set(!ui.queueOpen())"
          [title]="'player-bar.warteschlange' | t" [attr.aria-label]="'player-bar.warteschlange' | t">
          <app-icon name="list" />
          @if (player.activeQueue().length > 0) {
            <span class="queue-count">{{ player.activeQueue().length }}</span>
          }
        </button>

        <button class="ctrl-btn expand-btn" (click)="ui.nowPlayingExpanded.set(true)" [title]="'player-bar.vollbild-player' | t" [attr.aria-label]="'player-bar.vollbild-player' | t">
          <app-icon name="fullscreen" />
        </button>
      </div>
    </footer>

    <!-- the navigation of a phone: the most used views, the rest under More (the side bar as a drawer) -->
    <nav class="mobile-bottom-nav">
      <button [class.active]="ui.activeNav() === 'discover'" (click)="ui.navigate('discover')">
        <app-icon name="home" /><small>{{ 'player-bar.start' | t }}</small>
      </button>
      <button [class.active]="ui.activeNav() === 'albums'" (click)="ui.navigate('albums')">
        <app-icon name="album" /><small>{{ 'player-bar.alben' | t }}</small>
      </button>
      <button [class.active]="ui.activeNav() === 'artists'" (click)="ui.navigate('artists')">
        <app-icon name="artists" /><small>{{ 'player-bar.interpreten' | t }}</small>
      </button>
      @if (plugins.menus()[0]; as menu) {
        <button [class.active]="ui.activePluginMenu() === menu.tag" (click)="openMenu(menu.tag)">
          <app-icon [name]="menuIcon(menu)" /><small>{{ menu.title }}</small>
        </button>
      }
      <button [class.active]="ui.sidebarOpen()" (click)="ui.sidebarOpen.set(!ui.sidebarOpen())">
        <app-icon name="more" /><small>{{ 'player-bar.more' | t }}</small>
      </button>
    </nav>
  `
})
export class PlayerBarComponent {
  readonly player = inject(PlayerStore);
  readonly ui = inject(UiStore);
  readonly plugins = inject(PluginsStore);
  private router = inject(Router);
  protected readonly clickRatio = clickRatio;

  openMenu(tag: string): void {
    this.ui.closeDrawers();
    this.router.navigate(['/menu', tag]);
  }

  menuIcon(menu: { icon?: string }): IconName {
    return iconOfFile(menu.icon) ?? 'plugin';
  }
}
