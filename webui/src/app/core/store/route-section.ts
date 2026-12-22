/** The sections of the app: the first part of the path of its URL (app.routes.ts) */
export type NavSection =
  | 'discover'
  | 'search'
  | 'albums'
  | 'artists'
  | 'folders'
  | 'playlists'
  | 'favorites'
  | 'randommix'
  | 'alarms'
  | 'menu'
  | 'monitor'
  | 'settings';

/** the parts of the path of a URL of the app, without query and fragment: /albums/5?sort=new → ['albums', '5'] */
export function urlSegments(url: string): string[] {
  return url.split(/[?#]/)[0].split('/').filter(Boolean);
}

/** the section a URL of the app shows (the start page for the bare address) */
export function sectionOf(url: string): NavSection {
  return (urlSegments(url)[0] ?? 'discover') as NavSection;
}
