import { createApi, fetchBaseQuery } from '@reduxjs/toolkit/query/react';
import { getAccessToken } from './auth';

/**
 * The one RTK Query API for the whole portal. The shell puts its reducer and middleware in the
 * store; each remote adds its own endpoints with `baseApi.injectEndpoints(...)`. Because this
 * package is a Module Federation singleton, the shell and every remote see the SAME instance,
 * so they share one cache.
 */
export const baseApi = createApi({
  reducerPath: 'api',
  baseQuery: fetchBaseQuery({
    baseUrl: '/api/v1',
    // Every request carries the signed-in user's access token. The API validates it on every call.
    prepareHeaders: async (headers) => {
      const token = await getAccessToken();
      if (token) headers.set('Authorization', `Bearer ${token}`);
      return headers;
    },
  }),
  tagTypes: ['Account', 'Balance', 'Transactions', 'Profile'],
  endpoints: () => ({}),
});
