import { Component, DOCUMENT, OnInit, effect, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { UiStore } from './core/store/ui.store';
import { LibraryStore } from './core/store/library.store';
import { I18nService } from './core/i18n/i18n.service';
import { SidebarComponent } from './layout/sidebar.component';
import { ConnectionBannerComponent } from './layout/connection-banner.component';
import { TopbarComponent } from './layout/topbar.component';
import { QueueDrawerComponent } from './layout/queue-drawer.component';
import { PlayerBarComponent } from './layout/player-bar.component';
import { NowPlayingOverlayComponent } from './layout/now-playing-overlay.component';
import { ModalsComponent } from './layout/modals.component';
import { PlayerPopoverComponent } from './layout/player-popover.component';

@Component({
  selector: 'app-root',
  imports: [
    RouterOutlet,
    SidebarComponent,
    TopbarComponent,
    QueueDrawerComponent,
    PlayerBarComponent,
    NowPlayingOverlayComponent,
    PlayerPopoverComponent,
    ModalsComponent,
    ConnectionBannerComponent
  ],
  templateUrl: './app.html'
  // app.scss is global (styles.scss @use)
})
export class App implements OnInit {
  readonly ui = inject(UiStore);

  private readonly library = inject(LibraryStore);

  constructor() {
    // the theme and the language of the stores on the page: <html data-theme lang> (the stores touch no DOM)
    const root = inject(DOCUMENT).documentElement;
    const i18n = inject(I18nService);
    effect(() => root.setAttribute('data-theme', this.ui.theme()));
    effect(() => { root.lang = i18n.language(); });
  }

  ngOnInit(): void {
    this.library.preload();
  }
}
