import { Routes } from '@angular/router';
import { authGuard, guestGuard } from './core/auth.guard';
import { canGuard } from './core/auth/can.guard';

export const routes: Routes = [
  { path: '', pathMatch: 'full', loadComponent: () => import('./pages/home/home').then(m => m.Home), title: 'MIZAN – Ton activité. Ton identité financière.' },
  { path: 'connexion', canActivate: [guestGuard], loadComponent: () => import('./pages/login/login').then(m => m.Login), title: 'Connexion – MIZAN' },
  { path: 'inscription', canActivate: [guestGuard], loadComponent: () => import('./pages/register/register').then(m => m.Register), title: 'Inscription – MIZAN' },
  { path: 'demarrage', redirectTo: 'inscription' },
  { path: 'invitation/:jeton', canActivate: [authGuard], loadComponent: () => import('./pages/invitation/invitation').then(m => m.InvitationPage), title: 'Invitation – MIZAN' },
  { path: 'app/saisie', canActivate: [authGuard, canGuard('enter')], loadComponent: () => import('./pages/saisie/saisie').then(m => m.Saisie), title: 'Saisie – MIZAN' },
  { path: 'saisie', redirectTo: 'app/saisie' },
  { path: 'validation', canActivate: [authGuard, canGuard('enter')], loadComponent: () => import('./pages/validation/validation').then(m => m.Validation), title: 'Validation – MIZAN' },
  { path: 'app/tableau-de-bord', canActivate: [authGuard, canGuard('view_dashboard')], loadComponent: () => import('./pages/dashboard/dashboard').then(m => m.DashboardPage), title: 'Tableau de bord – MIZAN' },
  { path: 'dashboard', redirectTo: 'app/tableau-de-bord' },
  { path: 'app/historique', canActivate: [authGuard, canGuard('enter')], loadComponent: () => import('./pages/transactions/transactions').then(m => m.Transactions), title: 'Historique – MIZAN' },
  { path: 'transactions', redirectTo: 'app/historique' },
  { path: 'app/equipe', canActivate: [authGuard, canGuard('view_team')], loadComponent: () => import('./pages/team/team').then(m => m.TeamPage), title: 'Équipe – MIZAN' },
  { path: 'app/passeport', canActivate: [authGuard, canGuard('generate_passport')], loadComponent: () => import('./pages/passport/passport').then(m => m.PassportPage), title: 'Passeport – MIZAN' },
  { path: '**', redirectTo: '' },
];
