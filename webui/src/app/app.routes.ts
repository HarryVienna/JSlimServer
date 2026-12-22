import { Routes } from '@angular/router';

/** One route per view; the open album, artist and playlist are in the URL (deep links, back button) */
export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'discover' },
  { path: 'discover', loadComponent: () => import('./features/discover-view.component').then(m => m.DiscoverViewComponent) },
  { path: 'search', loadComponent: () => import('./features/search-view.component').then(m => m.SearchViewComponent) },
  { path: 'albums', loadComponent: () => import('./features/albums-view.component').then(m => m.AlbumsViewComponent) },
  {
    path: 'albums/:id',
    loadComponent: () => import('./features/album-detail-view.component').then(m => m.AlbumDetailViewComponent)
  },
  { path: 'artists', loadComponent: () => import('./features/artists-view.component').then(m => m.ArtistsViewComponent) },
  {
    path: 'artists/:id',
    loadComponent: () => import('./features/artists-view.component').then(m => m.ArtistsViewComponent)
  },
  {
    path: 'playlists',
    loadComponent: () => import('./features/playlists-view.component').then(m => m.PlaylistsViewComponent)
  },
  {
    path: 'playlists/:id',
    loadComponent: () => import('./features/playlists-view.component').then(m => m.PlaylistsViewComponent)
  },
  { path: 'randommix', loadComponent: () => import('./features/randommix-view.component').then(m => m.RandomMixViewComponent) },
  { path: 'folders', loadComponent: () => import('./features/folders-view.component').then(m => m.FoldersViewComponent) },
  {
    path: 'menu/:tag',
    loadComponent: () => import('./features/plugins/menu-browser.component').then(m => m.MenuBrowserComponent)
  },
  {
    path: 'favorites',
    loadComponent: () => import('./features/favorites-view.component').then(m => m.FavoritesViewComponent)
  },
  { path: 'alarms', loadComponent: () => import('./features/alarms-view.component').then(m => m.AlarmsViewComponent) },
  {
    path: 'monitor',
    loadComponent: () => import('./features/monitor/monitor-view.component').then(m => m.MonitorViewComponent)
  },
  {
    path: 'settings',
    loadComponent: () => import('./features/settings-view.component').then(m => m.SettingsViewComponent)
  },
  {
    path: 'settings/plugins',
    data: { plugins: true },
    loadComponent: () => import('./features/settings-view.component').then(m => m.SettingsViewComponent)
  },
  {
    path: 'settings/plugins/:id',
    data: { plugins: true },
    loadComponent: () => import('./features/settings-view.component').then(m => m.SettingsViewComponent)
  },
  { path: '**', redirectTo: 'discover' }
];
