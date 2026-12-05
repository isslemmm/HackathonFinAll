import { Action, Role } from '../api/models';

export const PERMISSIONS: Record<Role, readonly Action[]> = {
  OWNER: ['enter', 'view_all_transactions', 'view_dashboard', 'generate_passport', 'view_team', 'manage_members'],
  PARTNER: ['enter', 'view_all_transactions', 'view_dashboard', 'view_team'],
  CONTRIBUTOR: ['enter', 'view_team'],
};

export function can(role: Role | null, action: Action): boolean {
  return role !== null && PERMISSIONS[role].includes(action);
}
