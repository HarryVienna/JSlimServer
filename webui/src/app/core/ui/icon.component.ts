import { Component, computed, input } from '@angular/core';
import {
  LucideActivity,
  LucideAlarmClock,
  LucideArrowDown,
  LucideArrowLeft,
  LucideArrowRight,
  LucideArrowUp,
  LucideAudioLines,
  LucideCheck,
  LucideChevronDown,
  LucideChevronLeft,
  LucideChevronRight,
  LucideDices,
  LucideDisc3,
  LucideDynamicIcon,
  LucideEllipsis,
  LucideExternalLink,
  LucideFlag,
  LucideFolder,
  LucideGlobe,
  LucideGripVertical,
  LucideHeart,
  LucideHourglass,
  LucideHouse,
  LucideIconData,
  LucideInfo,
  LucideLayoutGrid,
  LucideLibrary,
  LucideList,
  LucideListMusic,
  LucideListPlus,
  LucideListStart,
  LucideMapPin,
  LucideMaximize,
  LucideMenu,
  LucideMinimize,
  LucideMoon,
  LucidePause,
  LucidePencil,
  LucidePlay,
  LucidePlus,
  LucidePower,
  LucidePuzzle,
  LucideRadio,
  LucideRepeat,
  LucideRepeat1,
  LucideRotateCw,
  LucideSave,
  LucideSearch,
  LucideServer,
  LucideSettings,
  LucideShuffle,
  LucideSkipBack,
  LucideSkipForward,
  LucideStar,
  LucideSun,
  LucideTrash,
  LucideTrendingUp,
  LucideUser,
  LucideUsers,
  LucideVolume1,
  LucideVolume2,
  LucideVolumeX,
  LucideWifiOff,
  LucideTriangleAlert,
  LucideLoaderCircle,
  LucideSlidersHorizontal,
  LucideX
} from '@lucide/angular';

/**
 * The icons of the WebUI, by a name of their meaning (one set: Lucide). Only these are in the bundle; an icon is
 * changed here for the whole interface.
 */
const ICONS = {
  'activity': LucideActivity.icon,
  'add': LucidePlus.icon,
  'add-to-queue': LucideListPlus.icon,
  'alarm': LucideAlarmClock.icon,
  'album': LucideDisc3.icon,
  'arrow-down': LucideArrowDown.icon,
  'arrow-up': LucideArrowUp.icon,
  'artist': LucideUser.icon,
  'artists': LucideUsers.icon,
  'back': LucideArrowLeft.icon,
  'check': LucideCheck.icon,
  'chevron-down': LucideChevronDown.icon,
  'chevron-left': LucideChevronLeft.icon,
  'chevron-right': LucideChevronRight.icon,
  'close': LucideX.icon,
  'delete': LucideTrash.icon,
  'edit': LucidePencil.icon,
  'external': LucideExternalLink.icon,
  'favorite': LucideHeart.icon,
  'flag': LucideFlag.icon,
  'folder': LucideFolder.icon,
  'forward': LucideArrowRight.icon,
  'fullscreen': LucideMaximize.icon,
  'fullscreen-exit': LucideMinimize.icon,
  'globe': LucideGlobe.icon,
  'grid': LucideLayoutGrid.icon,
  'home': LucideHouse.icon,
  'info': LucideInfo.icon,
  'library': LucideLibrary.icon,
  'list': LucideList.icon,
  'menu': LucideMenu.icon,
  'more': LucideEllipsis.icon,
  'music': LucideAudioLines.icon,
  'next': LucideSkipForward.icon,
  'pause': LucidePause.icon,
  'pin': LucideMapPin.icon,
  'play': LucidePlay.icon,
  'play-next': LucideListStart.icon,
  'playlist': LucideListMusic.icon,
  'plugin': LucidePuzzle.icon,
  'power': LucidePower.icon,
  'previous': LucideSkipBack.icon,
  'radio': LucideRadio.icon,
  'random': LucideDices.icon,
  'repeat': LucideRepeat.icon,
  'repeat-one': LucideRepeat1.icon,
  'rescan': LucideRotateCw.icon,
  'save': LucideSave.icon,
  'search': LucideSearch.icon,
  'server': LucideServer.icon,
  'settings': LucideSettings.icon,
  'shuffle': LucideShuffle.icon,
  'sleep': LucideHourglass.icon,
  'star': LucideStar.icon,
  'theme-light': LucideSun.icon,
  'theme-dark': LucideMoon.icon,
  'trending': LucideTrendingUp.icon,
  'volume': LucideVolume2.icon,
  'volume-low': LucideVolume1.icon,
  'volume-off': LucideVolumeX.icon,
  'offline': LucideWifiOff.icon,
  'warning': LucideTriangleAlert.icon,
  'loading': LucideLoaderCircle.icon,
  'filter': LucideSlidersHorizontal.icon,
  'grip': LucideGripVertical.icon
} satisfies Record<string, LucideIconData>;

export type IconName = keyof typeof ICONS;

const FILLED = new Set<IconName>(['play', 'pause', 'next', 'previous']);

/** the icon of the set an icon file names (plugins/X/html/images/radio.png → radio), null: none */
export function iconOfFile(path: string | null | undefined): IconName | null {
  const file = (path ?? '').split('/').pop()?.replace(/\.[a-z]+$/i, '') ?? '';
  return isIconName(file) ? file : null;
}

/** whether a name is one of the icons (for names that come from the server, e.g. menu icons) */
export function isIconName(name: string | null | undefined): name is IconName {
  return !!name && name in ICONS;
}

/**
 * An icon: {@code <app-icon name="play" />}, in the size of the text around it unless a size is given; it takes
 * the colour of the text (currentColor). Decorative — the button around it carries the label (aria-label/title).
 */
@Component({
  selector: 'app-icon',
  imports: [LucideDynamicIcon],
  host: { class: 'app-icon', 'aria-hidden': 'true', '[class.filled]': 'filled()' },
  template: `<svg [lucideIcon]="data()" [size]="size()" [strokeWidth]="stroke()"></svg>`
})
export class IconComponent {
  readonly name = input.required<IconName>();
  /** pixels; default 1.15em of the text around it, through the styles */
  readonly size = input<number | string>('1.15em');
  readonly stroke = input<number>(2);

  readonly data = computed(() => ICONS[this.name()]);
  /** the transport keys are filled shapes (as on the players), the others lines */
  readonly filled = computed(() => FILLED.has(this.name()));
}
