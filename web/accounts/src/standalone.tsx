import { createRoot } from 'react-dom/client';
import { Provider } from 'react-redux';
import { MemoryRouter } from 'react-router-dom';
import { configureStore } from '@reduxjs/toolkit';
import { baseApi, initAuth, isAuthenticated, login } from '@harbour/shared';
import AccountsApp from './AccountsApp';

// Stand-in for the shell, so this remote can be developed alone at http://localhost:3001/.
// It signs in through Keycloak like the shell does.
const store = configureStore({
  reducer: { [baseApi.reducerPath]: baseApi.reducer },
  middleware: (getDefault) => getDefault().concat(baseApi.middleware),
});

initAuth().then(() => {
  if (!isAuthenticated()) {
    void login();
    return;
  }
  createRoot(document.getElementById('root')!).render(
    <Provider store={store}>
      <MemoryRouter>
        <AccountsApp />
      </MemoryRouter>
    </Provider>,
  );
});
