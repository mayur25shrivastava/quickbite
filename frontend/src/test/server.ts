import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';

/** The API gateway URL used by the code under test (VITE_API_URL is not set in tests). */
export const API = 'http://localhost:8080';

/** A fake API. Every test registers the answers it needs with server.use(...); unknown calls fail the test. */
export const server = setupServer(
  // The optional AI extras on the restaurant pages: by default "nothing to show". A test that cares registers its own answer.
  http.get(`${API}/api/ai/restaurants/:id/review-summary`, ({ params }) =>
    HttpResponse.json({
      restaurantId: params.id, reviewCount: 0, avgRating: 0, positive: 0, neutral: 0, negative: 0, aspects: {},
      summary: 'No reviews yet.', updatedAt: null,
    }),
  ),
  http.get(`${API}/api/ai/recommendations`, () => HttpResponse.json({ source: 'POPULAR', items: [] })),
);
