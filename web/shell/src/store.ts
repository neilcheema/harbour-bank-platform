import { configureStore } from '@reduxjs/toolkit';
import { baseApi } from '@harbour/shared';

// Only the shared API cache lives here. Who is signed in is not Redux state: it comes from the Keycloak
// singleton in @harbour/shared, and tokens deliberately stay out of any store a script could serialise.
export const store = configureStore({
  reducer: { [baseApi.reducerPath]: baseApi.reducer },
  middleware: (getDefault) => getDefault().concat(baseApi.middleware),
});

export type RootState = ReturnType<typeof store.getState>;
export type AppDispatch = typeof store.dispatch;
