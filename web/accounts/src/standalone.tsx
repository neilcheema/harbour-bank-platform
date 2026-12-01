import { createRoot } from 'react-dom/client';
import { Provider } from 'react-redux';
import { MemoryRouter } from 'react-router-dom';
import { configureStore } from '@reduxjs/toolkit';
import { baseApi } from '@harbour/shared';
import AccountsApp from './AccountsApp';

// Stand-in for the shell, so this remote can be developed alone. Set the customer in the query string:
// http://localhost:3001/?customerId=<uuid>
const customerId = new URLSearchParams(location.search).get('customerId');
const store = configureStore({
  reducer: { [baseApi.reducerPath]: baseApi.reducer, session: () => ({ customerId }) },
  middleware: (getDefault) => getDefault().concat(baseApi.middleware),
});

createRoot(document.getElementById('root')!).render(
  <Provider store={store}>
    <MemoryRouter>
      <AccountsApp />
    </MemoryRouter>
  </Provider>,
);
