import { Routes } from '@angular/router';

import { HOME_PATH, NAVIGATION } from './layout/navigation';

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: HOME_PATH },
  ...NAVIGATION.map((item) => ({
    path: item.path,
    title: item.labelKey,
    data: { titleKey: item.labelKey },
    loadComponent: () => import('./pages/coming-soon/coming-soon').then((m) => m.ComingSoon),
  })),
  { path: '**', redirectTo: HOME_PATH },
];
