import { Component, inject } from '@angular/core';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { UiStore } from '../core/store/ui.store';
import { PlayerStore } from '../core/store/player.store';

/**
 * The players to switch to, with play/pause, power and volume of each. One popover for both pills (the side bar's,
 * the top row's on a phone), at the level of the shell: inside the side bar it would lie in the drawer that a phone
 * moves out of the screen with a transform. Where it opens is a matter of the breakpoint (_shell.scss).
 */
@Component({
  imports: [TPipe, IconComponent],
  selector: 'app-player-popover',
  host: { style: 'display: contents' },
  template: `
    @if (ui.playerPopoverOpen()) {
      <div class="popover-backdrop" (click)="ui.playerPopoverOpen.set(false)"></div>
      <div class="player-popover" role="dialog" [attr.aria-label]="'sidebar.player-wechseln-oder-lautstarke-anpassen' | t">
        <div class="popover-header">
          <span>{{ 'sidebar.verbundene-player' | t: { p0: player.players().length } }}</span>
        </div>
        @for (p of player.players(); track p.playerid) {
          <div
            class="player-card-item"
            [class.selected]="p.playerid === player.activePlayer().playerid"
            (click)="ui.selectPlayer(p.playerid)">
            <div class="p-row-top">
              <div class="p-title-group">
                <span class="status-led" [class.playing]="p.mode === 'play'" [class.on]="p.power === 1"></span>
                <div>
                  <div class="p-item-name">{{ p.name }}</div>
                  <div class="p-item-meta">{{ p.modelname }} • {{ p.ip }}</div>
                </div>
              </div>
              <div class="p-Quick-btns">
                <button
                  class="icon-btn-sm"
                  [class.active]="p.mode === 'play'"
                  (click)="$event.stopPropagation(); player.togglePlayPause(p.playerid)"
                  [title]="'sidebar.play-pause' | t" [attr.aria-label]="'sidebar.play-pause' | t">
                  <app-icon [name]="p.mode === 'play' ? 'pause' : 'play'" />
                </button>
                <button
                  class="icon-btn-sm power-btn"
                  [class.on]="p.power === 1"
                  (click)="$event.stopPropagation(); player.togglePower(p.playerid)"
                  [title]="'sidebar.ein-aus' | t" [attr.aria-label]="'sidebar.ein-aus' | t">
                  <app-icon name="power" />
                </button>
              </div>
            </div>
            <div class="p-row-vol" (click)="$event.stopPropagation()">
              <span class="vol-icon"><app-icon name="volume" /></span>
              <input
                type="range"
                min="0"
                max="100"
                [value]="p.volume"
                (input)="player.setVolume(p.playerid, $any($event.target).value)" />
              <span class="vol-num">{{ p.volume }}%</span>
            </div>
          </div>
        }
      </div>
    }
  `
})
export class PlayerPopoverComponent {
  readonly player = inject(PlayerStore);
  readonly ui = inject(UiStore);
}
