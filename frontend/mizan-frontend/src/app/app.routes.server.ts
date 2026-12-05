import { RenderMode, ServerRoute } from '@angular/ssr';

export const serverRoutes: ServerRoute[] = [
  { path: 'validation', renderMode: RenderMode.Client },
  { path: 'app/saisie', renderMode: RenderMode.Client },
  { path: 'app/historique', renderMode: RenderMode.Client },
  { path: 'app/tableau-de-bord', renderMode: RenderMode.Client },
  { path: 'app/equipe', renderMode: RenderMode.Client },
  { path: 'app/passeport', renderMode: RenderMode.Client },
  {
    path: 'invitation/:jeton',
    renderMode: RenderMode.Client
  },
  {
    path: '**',
    renderMode: RenderMode.Prerender
  }
];
