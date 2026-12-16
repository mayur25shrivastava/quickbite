import type { LocationUpdate, StatusUpdate, TrackingSnapshot } from '../api/types';

export interface TrackPoint {
  lat: number;
  lng: number;
}

/** Everything the order page needs to draw the live view. */
export interface TrackingState {
  status: TrackingSnapshot['status'] | null;
  stage: TrackingSnapshot['stage'];
  progress: number | null;
  updatedAt: string | null;
  /** Positions in the order received, oldest first; the last one is where the courier is now. */
  trail: TrackPoint[];
}

export const INITIAL_TRACKING: TrackingState = { status: null, stage: null, progress: null, updatedAt: null, trail: [] };

const MAX_TRAIL = 200;

export type TrackingEvent =
  | { name: 'snapshot'; data: TrackingSnapshot }
  | { name: 'location'; data: LocationUpdate }
  | { name: 'status'; data: StatusUpdate };

/** Applies one server event to the state. Pure, so it is easy to test. */
export function applyTrackingEvent(state: TrackingState, event: TrackingEvent): TrackingState {
  switch (event.name) {
    case 'snapshot': {
      const s = event.data;
      // A snapshot after a reconnect replaces what we knew; the trail restarts from the current position.
      const trail = s.lat !== null && s.lng !== null ? [{ lat: s.lat, lng: s.lng }] : [];
      return { status: s.status, stage: s.stage, progress: s.progress, updatedAt: s.updatedAt, trail };
    }
    case 'location': {
      const l = event.data;
      const trail = [...state.trail, { lat: l.lat, lng: l.lng }].slice(-MAX_TRAIL);
      return { ...state, stage: l.stage, progress: l.progress, updatedAt: l.recordedAt, trail };
    }
    case 'status': {
      // A new leg starts at the restaurant: the progress bar goes back to zero.
      const progress = event.data.status === 'PICKED_UP' ? 0 : state.progress;
      return { ...state, status: event.data.status, progress, updatedAt: event.data.at };
    }
  }
}

/** Reads the JSON of an SSE event; anything that is not one of our three events (or not JSON) is ignored. */
export function parseTrackingEvent(name: string, data: string): TrackingEvent | null {
  if (name !== 'snapshot' && name !== 'location' && name !== 'status') {
    return null;
  }
  try {
    return { name, data: JSON.parse(data) } as TrackingEvent;
  } catch {
    return null;
  }
}
