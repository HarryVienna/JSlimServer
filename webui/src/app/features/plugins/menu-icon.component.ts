import { Component, computed, input, linkedSignal } from '@angular/core';
import { MenuEntry } from '../../core/models/lms.models';
import { IconComponent, IconName } from '../../core/ui/icon.component';

/**
 * The icons of the WebUI for the icon names of LMS menus (like Material Skin, which draws its own for the LMS icons):
 * by the name of the icon file, not by plugin.
 */
const ICONS: Record<string, IconName> = {
  radiosearch: 'search',
  search: 'search',
  radiolocal: 'pin',
  local: 'pin',
  countries: 'flag',
  radioworld: 'globe',
  language: 'globe',
  genres: 'music',
  radiomusic: 'music',
  popular: 'trending',
  radiopresets: 'star',
  radio: 'radio'
};

/** The icon of an entry of a plugin menu: a line icon for a known icon name, else its picture, else a symbol */
@Component({
  selector: 'app-menu-icon',
  imports: [IconComponent],
  host: { class: 'menu-icon' },
  template: `
    @if (name(); as icon) {
      <app-icon [name]="icon" />
    } @else if (entry().image && !broken()) {
      <img [src]="entry().image" alt="" loading="lazy" (error)="broken.set(true)" />
    } @else {
      <app-icon [name]="entry().isaudio ? 'radio' : entry().hasitems ? 'folder' : 'info'" />
    }
  `
})
export class MenuIconComponent {
  readonly entry = input.required<MenuEntry>();
  /** the picture could not be loaded; a new picture is tried again (the entries of a level are kept by position) */
  readonly broken = linkedSignal<string | undefined, boolean>({ source: () => this.entry().image, computation: () => false });

  readonly name = computed<IconName | null>(() => {
    const e = this.entry();
    const file = e.image?.split('/').pop()?.replace(/\.[a-z]+$/i, '') ?? '';
    return ICONS[file] ?? (e.type === 'search' ? 'search' : null);
  });
}
