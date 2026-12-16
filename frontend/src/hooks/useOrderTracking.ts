import { fetchEventSource } from '@microsoft/fetch-event-source';
import { useEffect, useReducer, useState } from 'react';
import { API_URL, currentAccessToken, refreshTokens } from '../api/client';
import {
  applyTrackingEvent,
  INITIAL_TRACKING,
  parseTrackingEvent,
  type TrackingEvent,
  type TrackingState,
} from './trackingState';

export type ConnectionState = 'connecting' | 'live' | 'reconnecting' | 'ended' | 'unavailable';

/** Thrown inside the callbacks to make fetch-event-source stop retrying. */
class FatalStreamError extends Error {}

const RETRY_MS = 3000;
/** A 404 right after ordering means "delivery not created yet"; give up after about a minute. */
const MAX_NOT_FOUND = 20;

const reduce = (current: TrackingState, event: TrackingEvent) => applyTrackingEvent(current, event);

/**
 * Follows an order live over Server-Sent Events.
 *
 * The browser's EventSource cannot send an Authorization header, so this uses fetch streaming
 * (@microsoft/fetch-event-source). It reconnects by itself and every new connection starts with a "snapshot" event,
 * so nothing is lost while disconnected. The token is read again for every attempt, so a refreshed token is used on
 * the next retry. 404 is retried (the delivery may not exist yet), 401 refreshes the token once, other errors stop.
 *
 * @param enabled false while the order cannot be tracked (nothing is connected then)
 */
export function useOrderTracking(
  orderId: string,
  enabled: boolean,
): { state: TrackingState; connection: ConnectionState } {
  const [state, dispatch] = useReducer(reduce, INITIAL_TRACKING);
  const [connection, setConnection] = useState<ConnectionState>('connecting');

  useEffect(() => {
    if (!enabled) {
      return;
    }
    const controller = new AbortController();
    let delivered = false;
    let notFound = 0;
    let refreshedOnce = false;

    fetchEventSource(`${API_URL}/api/tracking/orders/${orderId}/stream`, {
      signal: controller.signal,
      openWhenHidden: true, // keep following when the tab is in the background
      fetch: (input, init) =>
        globalThis.fetch(input, {
          ...init,
          headers: { ...init?.headers, Authorization: `Bearer ${currentAccessToken() ?? ''}` },
        }),
      async onopen(response) {
        if (response.ok) {
          notFound = 0;
          setConnection('live');
          return;
        }
        if (response.status === 401 && !refreshedOnce && (await refreshTokens())) {
          refreshedOnce = true;
          throw new Error('token refreshed'); // retried at once with the new token
        }
        if (response.status === 404 && ++notFound <= MAX_NOT_FOUND) {
          setConnection('reconnecting');
          throw new Error('no delivery yet');
        }
        setConnection('unavailable');
        throw new FatalStreamError(`stream refused (${response.status})`);
      },
      onmessage(message) {
        const event = parseTrackingEvent(message.event, message.data);
        if (!event) {
          return;
        }
        dispatch(event);
        if (event.name === 'status' && event.data.status === 'DELIVERED') {
          delivered = true;
        } else if (event.name === 'snapshot' && event.data.status === 'DELIVERED') {
          delivered = true;
        }
      },
      onclose() {
        // The server closes the stream on purpose after DELIVERED; any other close means "reconnect".
        if (delivered) {
          setConnection('ended');
          throw new FatalStreamError('delivered');
        }
        setConnection('reconnecting');
        throw new Error('closed by the server or the network');
      },
      onerror(error) {
        if (error instanceof FatalStreamError) {
          throw error; // stop retrying
        }
        setConnection((current) => (current === 'unavailable' || current === 'ended' ? current : 'reconnecting'));
        return RETRY_MS;
      },
    }).catch(() => undefined); // only reached for a fatal error or when the page leaves

    return () => controller.abort();
  }, [orderId, enabled]);

  return { state, connection };
}
