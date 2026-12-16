import type { ConnectionState } from '../hooks/useOrderTracking';
import type { TrackingState } from '../hooks/trackingState';
import { formatTime } from './format';

const STAGE_TEXT = { TO_RESTAURANT: 'Courier is heading to the restaurant', TO_CUSTOMER: 'Courier is on the way to you' };

const CONNECTION_TEXT: Record<ConnectionState, string> = {
  connecting: 'Connecting…',
  live: 'Live',
  reconnecting: 'Reconnecting…',
  ended: 'Finished',
  unavailable: 'Live view not available',
};

const SIZE = 240;
const PAD = 16;

/** Scales the trail into a small SVG box. There is no map service: the dots show the route relative to each other. */
function toPoints(trail: TrackingState['trail']): { x: number; y: number }[] {
  const lats = trail.map((p) => p.lat);
  const lngs = trail.map((p) => p.lng);
  const minLat = Math.min(...lats);
  const maxLat = Math.max(...lats);
  const minLng = Math.min(...lngs);
  const maxLng = Math.max(...lngs);
  const span = Math.max(maxLat - minLat, maxLng - minLng, 1e-9);
  const scale = (SIZE - 2 * PAD) / span;
  return trail.map((p) => ({
    x: PAD + (p.lng - minLng) * scale,
    y: SIZE - PAD - (p.lat - minLat) * scale, // north is up
  }));
}

export default function TrackingPanel({ state, connection }: { state: TrackingState; connection: ConnectionState }) {
  const points = toPoints(state.trail);
  const last = state.trail[state.trail.length - 1];
  const percent = Math.round((state.progress ?? 0) * 100);

  return (
    <section aria-label="Live tracking" className="rounded border border-stone-200 bg-white p-4">
      <div className="flex items-center justify-between">
        <h2 className="font-semibold">Live tracking</h2>
        <span
          className={`rounded px-2 py-0.5 text-xs ${connection === 'live' ? 'bg-green-100 text-green-800' : 'bg-stone-100 text-stone-600'}`}
          role="status"
        >
          {CONNECTION_TEXT[connection]}
        </span>
      </div>

      {state.stage && <p className="mt-2 text-sm">{STAGE_TEXT[state.stage]}</p>}
      {!last && <p className="mt-2 text-sm text-stone-500">Waiting for the courier&apos;s first position…</p>}

      {last && (
        <>
          <svg
            viewBox={`0 0 ${SIZE} ${SIZE}`}
            className="mt-3 h-60 w-60 rounded bg-stone-100"
            role="img"
            aria-label="Courier route"
          >
            <polyline
              fill="none"
              stroke="#fb923c"
              strokeWidth="2"
              points={points.map((p) => `${p.x},${p.y}`).join(' ')}
            />
            {points.length > 0 && <circle cx={points[points.length - 1].x} cy={points[points.length - 1].y} r="6" fill="#ea580c" />}
          </svg>
          <div className="mt-3" aria-label="Leg progress">
            <div className="h-2 w-full rounded bg-stone-200">
              <div className="h-2 rounded bg-orange-500" style={{ width: `${percent}%` }} />
            </div>
            <p className="mt-1 text-xs text-stone-500">
              {percent}% of this leg · position {last.lat.toFixed(5)}, {last.lng.toFixed(5)}
              {state.updatedAt ? ` · updated ${formatTime(state.updatedAt)}` : ''}
            </p>
          </div>
        </>
      )}
    </section>
  );
}
