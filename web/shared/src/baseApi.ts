import { createApi, fetchBaseQuery } from '@reduxjs/toolkit/query/react';

/**
 * The one RTK Query API for the whole portal. The shell puts its reducer and middleware in the
 * store; each remote adds its own endpoints with `baseApi.injectEndpoints(...)`. Because this
 * package is a Module Federation singleton, the shell and every remote see the SAME instance,
 * so they share one cache.
 */
export const baseApi = createApi({
  reducerPath: 'api',
  baseQuery: fetchBaseQuery({ baseUrl: '/api/v1' }),
  tagTypes: ['Account', 'Balance', 'Transactions'],
  endpoints: () => ({}),
});
