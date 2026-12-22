import { Component, inject } from '@angular/core';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { UiStore } from '../core/store/ui.store';
import { PlayerStore } from '../core/store/player.store';

@Component({
  imports: [TPipe, IconComponent],
  selector: 'app-topbar',
  host: { style: 'display: contents' },
  template: `
    <!-- only a phone has this row: wider, the side bar holds the player and the theme, the player bar the queue -->
    <header class="topbar">
      <!-- the player switcher -->
      <div class="player-switcher-wrap">
        <button class="player-pill" (click)="ui.playerPopoverOpen.set(!ui.playerPopoverOpen())">
          <span class="power-dot" [class.on]="player.activePlayer().power === 1" [class.playing]="player.activePlayer().mode === 'play'"></span>
          <div class="player-pill-info">
            <span class="p-name">{{ player.activePlayer().name }}</span>
          </div>
          <app-icon name="chevron-down" class="chevron" />
        </button>
      </div>

      <div class="topbar-actions">
        <!-- the queue -->
        <button
          class="top-icon-btn queue-toggle-btn"
          [class.active]="ui.queueOpen()"
          (click)="ui.queueOpen.set(!ui.queueOpen())"
          [title]="'topbar.warteschlange-ein-ausblenden' | t">
          <app-icon name="list" />
          @if (player.activeQueue().length > 0) {
            <span class="badge-count">{{ player.activeQueue().length }}</span>
          }
        </button>
      </div>
    </header>
  `
})
export class TopbarComponent {
  readonly player = inject(PlayerStore);
  readonly ui = inject(UiStore);
}
