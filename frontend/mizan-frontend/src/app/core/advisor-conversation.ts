import { AdvisorReport, FinancialStatement } from './models';

const normalized = (text: string) => text.trim().replace(/\s+/g, ' ').toLocaleLowerCase('fr');

/** Keep the immediate question even when an answer exceeds the bounded wire history. */
export function advisorHistoryText(reply: AdvisorReport): string {
  const question = reply.follow_up_question?.trim() ?? '';
  const action = reply.recommended_actions?.find(row => row.text?.trim())?.text.trim() ?? '';
  if (!question && !action) return safeText(reply.answer, 500);
  const tail = [safeText(action, 120), safeText(question, 240)].filter(Boolean).join('\n');
  return `${safeText(reply.answer, 499 - tail.length)}\n${tail}`;
}

function safeText(value: string, limit: number): string {
  return value.slice(0, limit).replace(/[\uD800-\uDBFF]$/, '');
}

/** Treat malformed transport data as a failed answer so the draft can be restored. */
export function meaningfulAdvisorReply(reply: AdvisorReport): AdvisorReport {
  if (!reply || typeof reply.answer !== 'string' || !reply.answer.trim()) throw new Error('Invalid Advisor response');
  const clean = (rows: FinancialStatement[] | undefined): FinancialStatement[] => {
    const seen = new Set<string>();
    return (Array.isArray(rows) ? rows : []).filter(row => {
      if (!row || typeof row.text !== 'string' || !row.text.trim()) return false;
      const key = normalized(row.text);
      if (seen.has(key)) return false;
      seen.add(key);
      return true;
    }).map(row => ({ ...row, text: row.text.trim() }));
  };
  const answer = reply.answer.trim();
  const limitations = [...new Set((Array.isArray(reply.limitations) ? reply.limitations : [])
    .filter(value => typeof value === 'string' && value.trim()).map(value => value.trim()))];
  const followUp = typeof reply.follow_up_question === 'string' ? reply.follow_up_question.trim() : '';
  return {
    ...reply, answer, limitations, follow_up_question: followUp || null,
    observed_facts: clean(reply.observed_facts), user_assumptions: clean(reply.user_assumptions),
    simulated_results: clean(reply.simulated_results),
    recommended_actions: clean(reply.recommended_actions).filter(row => !normalized(answer).includes(normalized(row.text))),
  };
}
