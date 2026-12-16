import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { createTicket, fetchMyTickets } from '../api/endpoints';
import type { Ticket } from '../api/types';
import { handoffNote, ticketHeadline } from '../components/ai/ticketText';
import ErrorMessage from '../components/ErrorMessage';
import { formatTime } from '../components/format';

const MAX_LENGTH = 1000; // the same limit as the server

function TicketCard({ ticket }: { ticket: Ticket }) {
  const note = handoffNote(ticket);
  return (
    <li className="rounded border border-stone-200 bg-white p-3">
      <p className="text-xs text-stone-500">{formatTime(ticket.createdAt)}</p>
      <p className="mt-1">{ticket.text}</p>
      <div className="mt-2 rounded bg-stone-50 p-2 text-sm">
        <p className="font-medium">{ticketHeadline(ticket)}</p>
        {ticket.autoReply && <p>{ticket.autoReply}</p>}
        {note && <p className="text-stone-600">{note}</p>}
        {ticket.resolution && <p>{ticket.resolution}</p>}
      </div>
    </li>
  );
}

/** Support: open a ticket and follow it. A ticket is answered by the AI when that is safe, otherwise a person takes over. */
export default function SupportPage() {
  const [params] = useSearchParams();
  const orderId = params.get('orderId') ?? undefined;
  const queryClient = useQueryClient();
  const [text, setText] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const textId = useId();

  const tickets = useQuery({
    queryKey: ['tickets'],
    queryFn: fetchMyTickets,
    // The triage happens a moment after the ticket is stored: poll while one is still waiting.
    refetchInterval: (query) => (query.state.data?.some((ticket) => ticket.status === 'OPEN') ? 2000 : false),
  });

  const create = useMutation({
    mutationFn: createTicket,
    onSuccess: () => {
      setText('');
      return queryClient.invalidateQueries({ queryKey: ['tickets'] });
    },
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (!text.trim()) {
      setProblem('Please describe what you need help with.');
      return;
    }
    setProblem(null);
    create.mutate({ text: text.trim(), orderId });
  }

  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold">Support</h1>
      <form onSubmit={onSubmit} aria-label="New ticket" className="space-y-2">
        {orderId && (
          <p className="text-sm text-stone-600">
            This message is about your order{' '}
            <Link to={`/orders/${orderId}`} className="text-orange-700 underline">
              {orderId.slice(0, 8)}
            </Link>
            .
          </p>
        )}
        <label htmlFor={textId} className="block text-sm">
          How can we help?
        </label>
        <textarea
          id={textId}
          rows={4}
          maxLength={MAX_LENGTH}
          className="w-full rounded border border-stone-300 px-2 py-1"
          value={text}
          onChange={(e) => setText(e.target.value)}
        />
        {problem && (
          <p role="alert" className="text-sm text-red-700">
            {problem}
          </p>
        )}
        <ErrorMessage error={create.error} />
        <button
          type="submit"
          disabled={create.isPending}
          className="rounded bg-orange-600 px-4 py-2 text-white hover:bg-orange-700 disabled:opacity-50"
        >
          {create.isPending ? 'Sending…' : 'Send'}
        </button>
      </form>

      <section aria-label="Your tickets">
        <h2 className="mb-2 text-lg font-semibold">Your messages</h2>
        {tickets.isPending && <p className="text-stone-500">Loading…</p>}
        <ErrorMessage error={tickets.error} />
        {tickets.data && tickets.data.length === 0 && <p className="text-stone-500">No messages yet.</p>}
        <ul className="space-y-2">
          {tickets.data?.map((ticket) => <TicketCard key={ticket.id} ticket={ticket} />)}
        </ul>
      </section>
    </div>
  );
}
