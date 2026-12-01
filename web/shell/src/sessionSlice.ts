import { createSlice, type PayloadAction } from '@reduxjs/toolkit';

/**
 * Placeholder for the signed-in user. Until the backend's Week 5 security work lands there is no
 * login, so the demo customer id is chosen by hand. Replace with the OIDC/JWT flow later.
 */
interface SessionState {
  customerId: string | null;
}

const initialState: SessionState = { customerId: localStorage.getItem('harbour.customerId') };

const slice = createSlice({
  name: 'session',
  initialState,
  reducers: {
    customerSelected(state, action: PayloadAction<string | null>) {
      state.customerId = action.payload;
      if (action.payload) localStorage.setItem('harbour.customerId', action.payload);
      else localStorage.removeItem('harbour.customerId');
    },
  },
});

export const { customerSelected } = slice.actions;
export const sessionReducer = slice.reducer;
