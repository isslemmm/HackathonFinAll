import { Routes } from '@angular/router';
import { authGuard, guestGuard } from './core/auth.guard';

export const routes: Routes = [
  { path: '', pathMatch: 'full', loadComponent: () => import('./pages/home/home').then(m => m.Home), title: 'MIZAN – Ton activité. Ton identité financière.' },
  { path: 'connexion', canActivate: [guestGuard], loadComponent: () => import('./pages/login/login').then(m => m.Login), title: 'Connexion – MIZAN' },
  { path: 'inscription', canActivate: [guestGuard], loadComponent: () => import('./pages/register/register').then(m => m.Register), title: 'Inscription – MIZAN' },
  { path: 'saisie', canActivate: [authGuard], loadComponent: () => import('./pages/saisie/saisie').then(m => m.Saisie), title: 'Saisie – MIZAN' },
  { path: 'validation', canActivate: [authGuard], loadComponent: () => import('./pages/validation/validation').then(m => m.Validation), title: 'Validation – MIZAN' },
  { path: 'dashboard', canActivate: [authGuard], loadComponent: () => import('./pages/dashboard/dashboard').then(m => m.DashboardPage), title: 'Tableau de bord – MIZAN' },
  { path: 'financial-passport', canActivate: [authGuard], loadComponent: () => import('./pages/financial-passport/financial-passport').then(m => m.FinancialPassportPage), title: 'Passeport financier – MIZAN' },
  { path: 'monitor', canActivate: [authGuard], loadComponent: () => import('./pages/monitor/monitor').then(m => m.Monitor), title: 'Santé financière – MIZAN' },
  { path: 'assistant', canActivate: [authGuard], loadComponent: () => import('./pages/assistant/assistant').then(m => m.Assistant), title: 'Assistant financier – MIZAN' },
  { path: 'transactions', canActivate: [authGuard], loadComponent: () => import('./pages/transactions/transactions').then(m => m.Transactions), title: 'Transactions – MIZAN' },
  { path: '**', redirectTo: '' },
];
