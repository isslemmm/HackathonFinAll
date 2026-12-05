export type Role = 'OWNER' | 'PARTNER' | 'CONTRIBUTOR';
export type InvitableRole = Exclude<Role, 'OWNER'>;
export type Action = 'enter' | 'view_all_transactions' | 'view_dashboard' | 'generate_passport' | 'view_team' | 'manage_members';
export type TxType = 'REVENU' | 'DEPENSE';
export type Provenance = 'DECLAREE' | 'JUSTIFIEE';

export interface Merchant { id: number; fullName: string; businessId?: number; businessName?: string; email?: string; }
export interface RegisterPayload { fullName: string; email: string; password: string; businessName: string; activityType: string; governorate: string; delegation: string; activityStartYear: number; }
export interface Transaction { id?: number; type: TxType; amountMillimes: number; category: string; description: string; date: string; provenance?: Provenance; recorded_by_name?: string; recorded_by?: number; }
export interface DraftLine { uid: number; type: TxType; amountTnd: number | null; category: string; description: string; date: string; needsReview: boolean; reviewReason?: string; }
export interface Dashboard { totalRevenusMillimes: number; totalDepensesMillimes: number; fluxNetMillimes: number; depensesParCategorie?: { category: string; totalMillimes: number }[]; parMois?: { month: string; revenusMillimes: number; depensesMillimes: number }[]; }
export interface Business { id: number; name: string; my_role: Role; member_count: number; }
export interface Member { id: number; user_id: number; full_name: string; role: Role; joined_at: string; is_me: boolean; }
export interface Invitation { id: number; email: string; role: InvitableRole; expires_at: string; token?: string; }
export interface InvitationPreview { business_name: string; invited_by: string; role: InvitableRole; expires_at: string; }
export interface DuplicateWarning { index: number; existing_id: number; recorded_by_name: string; transaction_date: string; amount: string; }
