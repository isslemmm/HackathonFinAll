/** Millimes (entiers) -> TND, uniquement pour l'affichage. 1 TND = 1000 millimes. */
export function millimesToTnd(millimes: number): number {
  return millimes / 1000;
}

/** TND saisi par l'utilisateur -> millimes entiers (jamais de flottants envoyés au back). */
export function tndToMillimes(tnd: string): number | null {
  const match = tnd.trim().match(/^(\d+)(?:[.,](\d{1,3}))?$/);
  if (!match) return null;
  const value = Number(match[1] + (match[2] ?? '').padEnd(3, '0'));
  return Number.isSafeInteger(value) && value > 0 ? value : null;
}

export function formatTnd(millimes: number | null | undefined, withSign = false): string {
  if (millimes === null || millimes === undefined) return '—';
  const n = new Intl.NumberFormat('fr-FR', { minimumFractionDigits: 0, maximumFractionDigits: 3 })
    .format(Math.abs(millimesToTnd(millimes)));
  const sign = millimes < 0 ? '−' : withSign && millimes > 0 ? '+' : '';
  return `${sign}${n} TND`;
}
