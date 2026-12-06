import { RenderMode, ServerRoute } from '@angular/ssr';

export const serverRoutes: ServerRoute[] = [
  { path: 'saisie', renderMode: RenderMode.Client },
  { path: 'validation', renderMode: RenderMode.Client },
  { path: 'dashboard', renderMode: RenderMode.Client },
  { path: 'financial-passport', renderMode: RenderMode.Client },
  { path: 'monitor', renderMode: RenderMode.Client },
  { path: 'assistant', renderMode: RenderMode.Client },
  { path: 'transactions', renderMode: RenderMode.Client },
  { path: '**', renderMode: RenderMode.Prerender },
];
