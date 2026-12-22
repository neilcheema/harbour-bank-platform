import { createRoot } from 'react-dom/client';
import { Provider } from 'react-redux';
import { BrowserRouter } from 'react-router-dom';
import { initAuth } from '@harbour/shared';
import { App } from './App';
import { store } from './store';
import './styles.css';

// Find out whether the browser already has a Keycloak session BEFORE the first render, so no page ever
// flashes "signed out" for a user who is signed in. If Keycloak is down this resolves to false and the
// Home page explains it.
initAuth().then(() => {
  createRoot(document.getElementById('root')!).render(
    <Provider store={store}>
      <BrowserRouter>
        <App />
      </BrowserRouter>
    </Provider>,
  );
});
