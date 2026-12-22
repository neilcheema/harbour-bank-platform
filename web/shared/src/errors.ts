import type { SerializedError } from '@reduxjs/toolkit';
import type { FetchBaseQueryError } from '@reduxjs/toolkit/query';
import type { ProblemDetail } from './types';

/** Turns an RTK Query error into a message a user can read. */
export function errorMessage(error: FetchBaseQueryError | SerializedError | undefined): string {
  if (!error) return '';
  if ('status' in error) {
    if (error.status === 'FETCH_ERROR') return 'Cannot reach the Harbour API. Is the backend running?';
    if (error.status === 401) return 'Your session has ended. Please sign in again.';
    const problem = error.data as ProblemDetail | undefined;
    if (problem?.errors?.length) return problem.errors.map((e) => `${e.field}: ${e.message}`).join('; ');
    return problem?.detail ?? problem?.title ?? `Request failed (${String(error.status)})`;
  }
  return error.message ?? 'Something went wrong';
}
