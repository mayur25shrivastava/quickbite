import { describe, expect, it } from 'vitest';
import type { LocationUpdate, TrackingSnapshot } from '../api/types';
import { applyTrackingEvent, INITIAL_TRACKING, parseTrackingEvent } from './trackingState';

const snapshot: TrackingSnapshot = {
  orderId: 'o1', status: 'ASSIGNED', courierId: 'c1', stage: 'TO_RESTAURANT', lat: 22.7, lng: 75.8, progress: 0.3,
  updatedAt: '2026-01-01T10:00:00Z',
};
const location = (lat: number, progress: number): LocationUpdate => ({
  orderId: 'o1', courierId: 'c1', stage: 'TO_RESTAURANT', lat, lng: 75.8, progress, recordedAt: '2026-01-01T10:00:03Z',
});

describe('applyTrackingEvent', () => {
  it('a snapshot with a position starts the trail', () => {
    const state = applyTrackingEvent(INITIAL_TRACKING, { name: 'snapshot', data: snapshot });

    expect(state.status).toBe('ASSIGNED');
    expect(state.trail).toEqual([{ lat: 22.7, lng: 75.8 }]);
    expect(state.progress).toBe(0.3);
  });

  it('a snapshot without a position leaves the trail empty', () => {
    const state = applyTrackingEvent(INITIAL_TRACKING, {
      name: 'snapshot',
      data: { ...snapshot, stage: null, lat: null, lng: null, progress: null, updatedAt: null },
    });

    expect(state.trail).toEqual([]);
    expect(state.status).toBe('ASSIGNED');
  });

  it('location events extend the trail and update progress', () => {
    let state = applyTrackingEvent(INITIAL_TRACKING, { name: 'snapshot', data: snapshot });
    state = applyTrackingEvent(state, { name: 'location', data: location(22.71, 0.4) });
    state = applyTrackingEvent(state, { name: 'location', data: location(22.72, 0.5) });

    expect(state.trail.map((p) => p.lat)).toEqual([22.7, 22.71, 22.72]);
    expect(state.progress).toBe(0.5);
  });

  it('a snapshot after a reconnect replaces the old trail', () => {
    let state = applyTrackingEvent(INITIAL_TRACKING, { name: 'location', data: location(22.71, 0.4) });
    state = applyTrackingEvent(state, { name: 'snapshot', data: snapshot });

    expect(state.trail).toHaveLength(1);
  });

  it('PICKED_UP resets the progress for the second leg', () => {
    let state = applyTrackingEvent(INITIAL_TRACKING, { name: 'location', data: location(22.71, 1) });
    state = applyTrackingEvent(state, { name: 'status', data: { orderId: 'o1', status: 'PICKED_UP', at: 'x' } });

    expect(state.status).toBe('PICKED_UP');
    expect(state.progress).toBe(0);
  });

  it('keeps the trail bounded', () => {
    let state = INITIAL_TRACKING;
    for (let i = 0; i < 500; i++) {
      state = applyTrackingEvent(state, { name: 'location', data: location(22 + i / 1000, 0.1) });
    }

    expect(state.trail.length).toBeLessThanOrEqual(200);
    expect(state.trail[state.trail.length - 1].lat).toBeCloseTo(22.499);
  });
});

describe('parseTrackingEvent', () => {
  it('parses the three known events', () => {
    expect(parseTrackingEvent('location', JSON.stringify(location(1, 0.1)))?.name).toBe('location');
    expect(parseTrackingEvent('snapshot', JSON.stringify(snapshot))?.name).toBe('snapshot');
  });

  it('ignores unknown event names and broken JSON', () => {
    expect(parseTrackingEvent('mystery', '{}')).toBeNull();
    expect(parseTrackingEvent('', '{}')).toBeNull();
    expect(parseTrackingEvent('location', '{not json')).toBeNull();
  });
});
