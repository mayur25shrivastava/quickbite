import type { Ticket } from '../../api/types';

/** Customer-facing wording for the state of a ticket. The raw codes (SENSITIVE, LOW_CONFIDENCE...) are internal. */
export function ticketHeadline(ticket: Ticket): string {
  switch (ticket.status) {
    case 'OPEN':
      return 'We are reading your message…';
    case 'AUTO_REPLIED':
      return 'Automatic answer';
    case 'HANDED_OFF':
      return 'A member of our team will look at this';
    case 'CLOSED':
      return 'Closed';
  }
}

/** One extra sentence for a hand-off, only where it helps the customer to know why. */
export function handoffNote(ticket: Ticket): string | null {
  if (ticket.status !== 'HANDED_OFF') {
    return null;
  }
  switch (ticket.handoffReason) {
    case 'SENSITIVE':
      return 'We marked it as urgent.';
    case 'USER_REQUESTED':
      return 'You asked to talk to a person.';
    default:
      return null;
  }
}
