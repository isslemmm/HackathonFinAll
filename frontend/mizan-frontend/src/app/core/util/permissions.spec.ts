import { describe, expect, it } from 'vitest';
import { can } from './permissions';

describe('permissions', () => {
  it('limits contributor access', () => {
    expect(can('CONTRIBUTOR', 'view_dashboard')).toBe(false);
    expect(can('CONTRIBUTOR', 'generate_passport')).toBe(false);
    expect(can('CONTRIBUTOR', 'enter')).toBe(true);
  });
  it('allows only the owner to manage members', () => {
    expect(can('OWNER', 'manage_members')).toBe(true);
    expect(can('PARTNER', 'manage_members')).toBe(false);
    expect(can('CONTRIBUTOR', 'manage_members')).toBe(false);
  });
  it('denies every action without a role', () => {
    expect(can(null, 'enter')).toBe(false);
    expect(can(null, 'view_team')).toBe(false);
  });
});
