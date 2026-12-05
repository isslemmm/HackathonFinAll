import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { ApiService, emptyLine } from './api.service';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';
import { API_URL } from './config';
import { DraftService } from './draft.service';
import { tndToMillimes } from './money';
import { Validation } from '../pages/validation/validation';

describe('Spring Boot integration', () => {
  let requests: HttpTestingController;
  let auth: AuthService;
  const router = { navigate: vi.fn(), navigateByUrl: vi.fn() };
  const login = (token: string) => ({
    userId: 42, businessId: 17, fullName: 'Merchant', businessName: 'Shop', email: 'fixture@example.test', token,
  });
  const token = () => `stub.${btoa(JSON.stringify({ exp: Math.floor(Date.now() / 1000) + 600 }))}.stub`;

  beforeEach(() => {
    localStorage.clear();
    router.navigate.mockClear();
    router.navigateByUrl.mockClear();
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(withInterceptors([authInterceptor])), provideHttpClientTesting(),
      { provide: Router, useValue: router },
    ] });
    requests = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(AuthService);
  });

  afterEach(() => {
    requests.verify();
    auth.logout();
  });

  function signIn() {
    const jwt = token();
    auth.login('fixture@example.test', 'fixture-only').subscribe();
    const request = requests.expectOne(`${API_URL}/api/auth/login`);
    expect(request.request.headers.has('Authorization')).toBe(false);
    request.flush(login(jwt));
    return jwt;
  }

  it('uses the registration JWT without issuing another login', () => {
    const jwt = token();
    auth.register({
      fullName: 'Merchant', email: 'fixture@example.test', password: 'fixture-only', businessName: 'Shop',
      activityType: 'Épicerie', governorate: 'Tunis', delegation: '', activityStartYear: 2024,
    }).subscribe();
    requests.expectOne(`${API_URL}/api/auth/register`).flush(login(jwt));
    expect(auth.authorizationToken()).toBe(jwt);
    expect(auth.merchant()?.businessId).toBe(17);
  });

  it('only sends the JWT to protected API requests and clears it on rejection', () => {
    const jwt = signIn();
    const http = TestBed.inject(HttpClient);
    const external = 'https://example.test/api/dashboard';
    http.get(external).subscribe();
    const outside = requests.expectOne(external);
    expect(outside.request.headers.has('Authorization')).toBe(false);
    outside.flush({});
    http.get(`${API_URL}/api/dashboard`).subscribe({ error: () => undefined });
    const protectedCall = requests.expectOne(`${API_URL}/api/dashboard`);
    expect(protectedCall.request.headers.get('Authorization')).toBe(`Bearer ${jwt}`);
    expect(protectedCall.request.headers.has('X-Merchant-Id')).toBe(false);
    protectedCall.flush({}, { status: 401, statusText: 'Unauthorized' });
    expect(auth.isLoggedIn()).toBe(false);
    expect(localStorage.getItem('mizan.merchant')).toBeNull();
    expect(router.navigate).toHaveBeenCalledWith(['/connexion'], { queryParams: { session: 'expired' } });
  });

  it('maps form fields and ledger responses without rounding excess precision', () => {
    signIn();
    const api = TestBed.inject(ApiService);
    api.createTransaction({ ...emptyLine('DEPENSE'), amountTnd: '12,345', category: 'RENT', date: '2026-05-05' }).subscribe();
    const write = requests.expectOne(`${API_URL}/api/transactions`);
    expect(write.request.body).toEqual({
      type: 'EXPENSE', amountMillimes: 12345, category: 'RENT', transactionDate: '2026-05-05', description: '',
    });
    const ledgerRow = {
      id: 1, type: 'EXPENSE', amountMillimes: 12345, category: 'RENT',
      transactionDate: '2026-05-05', description: null, provenance: 'DECLAREE',
    };
    write.flush(ledgerRow);
    api.getTransactions().subscribe(rows => expect(rows[0]).toMatchObject({ type: 'DEPENSE', date: '2026-05-05' }));
    requests.expectOne(`${API_URL}/api/transactions`).flush([ledgerRow]);
    expect(tndToMillimes('1.0001')).toBeNull();
  });

  it('blocks a second confirmation and retries only unacknowledged lines after validation rejection', async () => {
    signIn();
    const draft = TestBed.inject(DraftService);
    const first = { ...emptyLine(), amountTnd: '15', category: 'SALES' };
    const second = { ...emptyLine('DEPENSE'), amountTnd: '5', category: 'RENT' };
    draft.lines.set([first, second]);
    const page = TestBed.runInInjectionContext(() => new Validation());
    const saving = page.confirm();
    void page.confirm();
    requests.expectOne(`${API_URL}/api/transactions`).flush({ id: 1 });
    await Promise.resolve();
    requests.expectOne(`${API_URL}/api/transactions`).flush({}, { status: 400, statusText: 'Bad Request' });
    await saving;
    expect(draft.lines()).toEqual([second]);

    const retry = page.confirm();
    const write = requests.expectOne(`${API_URL}/api/transactions`);
    expect(write.request.body.category).toBe('RENT');
    write.flush({ id: 2 });
    await retry;
    expect(draft.lines()).toEqual([]);
  });

  it('requires ledger reconciliation before resending after an ambiguous failure', async () => {
    signIn();
    const draft = TestBed.inject(DraftService);
    const line = { ...emptyLine(), amountTnd: '15', category: 'SALES' };
    draft.lines.set([line]);
    const page = TestBed.runInInjectionContext(() => new Validation());
    const pending = page.confirm();
    requests.expectOne(`${API_URL}/api/transactions`).error(new ProgressEvent('network'));
    await pending;
    expect(draft.uncertainLine()).toBe(line.uid);
    await page.confirm();
    requests.expectNone(`${API_URL}/api/transactions`);
  });
});
