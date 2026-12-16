import { useMutation } from '@tanstack/react-query';
import { useId, useState, type FormEvent } from 'react';
import { sendChat } from '../../api/endpoints';
import type { ChatReply } from '../../api/types';
import ErrorMessage from '../ErrorMessage';

const MAX_LENGTH = 500; // the same limit as the server

type Message = { role: 'user'; text: string } | { role: 'assistant'; reply: ChatReply };

/**
 * The assistant: a floating button that opens a small chat. Answers are plain text (React escapes everything, so HTML in an
 * answer is shown as text, never run) and come with the facts they used, so the customer can check them.
 */
export default function ChatWidget() {
  const [open, setOpen] = useState(false);
  const [text, setText] = useState('');
  const [messages, setMessages] = useState<Message[]>([]);
  const inputId = useId();

  const chat = useMutation({
    mutationFn: sendChat,
    onSuccess: (reply) => setMessages((current) => [...current, { role: 'assistant', reply }]),
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const question = text.trim();
    if (!question || chat.isPending) {
      return;
    }
    setMessages((current) => [...current, { role: 'user', text: question }]);
    setText('');
    chat.mutate(question);
  }

  return (
    <div className="fixed bottom-4 right-4 z-10">
      {open && (
        <section
          aria-label="Assistant"
          className="mb-2 flex h-96 w-80 max-w-[calc(100vw-2rem)] flex-col rounded border border-stone-300 bg-white shadow-lg"
        >
          <h2 className="border-b border-stone-200 px-3 py-2 font-semibold">Ask QuickBite</h2>
          <div role="log" aria-live="polite" className="flex-1 space-y-2 overflow-y-auto px-3 py-2 text-sm">
            {messages.length === 0 && (
              <p className="text-stone-500">Ask about the menu, delivery, refunds or the status of an order.</p>
            )}
            {messages.map((message, index) =>
              message.role === 'user' ? (
                <p key={index} className="ml-8 rounded bg-orange-100 px-2 py-1">
                  {message.text}
                </p>
              ) : (
                <div key={index} className="mr-8 rounded bg-stone-100 px-2 py-1">
                  <p>{message.reply.answer}</p>
                  {message.reply.degraded && (
                    <p className="mt-1 text-xs text-amber-800">
                      The assistant is in limited mode right now: this is the closest information I have.
                    </p>
                  )}
                  {message.reply.citations.length > 0 && (
                    <ul aria-label="Sources" className="mt-1 text-xs text-stone-600">
                      {message.reply.citations.map((citation) => (
                        <li key={citation.index}>
                          [{citation.index}] {citation.title}
                        </li>
                      ))}
                    </ul>
                  )}
                </div>
              ),
            )}
            {chat.isPending && <p className="text-stone-500">Thinking…</p>}
          </div>
          <div className="px-3">
            <ErrorMessage error={chat.error} />
          </div>
          <form onSubmit={onSubmit} className="flex gap-2 border-t border-stone-200 p-2">
            <label htmlFor={inputId} className="sr-only">
              Your question
            </label>
            <input
              id={inputId}
              className="min-w-0 flex-1 rounded border border-stone-300 px-2 py-1"
              placeholder="Type your question"
              maxLength={MAX_LENGTH}
              value={text}
              onChange={(e) => setText(e.target.value)}
            />
            <button
              type="submit"
              disabled={!text.trim() || chat.isPending}
              className="rounded bg-orange-600 px-3 py-1 text-white hover:bg-orange-700 disabled:opacity-40"
            >
              Send
            </button>
          </form>
        </section>
      )}
      <button
        type="button"
        aria-expanded={open}
        onClick={() => setOpen((value) => !value)}
        className="rounded-full bg-stone-900 px-4 py-2 text-white shadow"
      >
        {open ? 'Close assistant' : 'Ask QuickBite'}
      </button>
    </div>
  );
}
