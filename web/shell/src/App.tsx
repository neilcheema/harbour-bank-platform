import { lazy } from 'react';
import { NavLink, Route, Routes } from 'react-router-dom';
import { currentUser, isAuthenticated, logout } from '@harbour/shared';
import { RemoteBoundary } from './RemoteBoundary';
import { Home } from './Home';

// Not bundled into the shell: fetched from the Accounts remote the first time /accounts is opened.
const AccountsApp = lazy(() => import('accounts/AccountsApp'));

export function App() {
  return (
    <div className="layout">
      <header className="topbar">
        <strong>Harbour</strong>
        <nav aria-label="Main">
          <NavLink to="/" end>
            Home
          </NavLink>
          <NavLink to="/accounts">Accounts</NavLink>
        </nav>
        {isAuthenticated() && (
          <button type="button" className="signout" onClick={() => void logout()}>
            Sign out ({currentUser()?.username})
          </button>
        )}
      </header>
      <main>
        <Routes>
          <Route path="/" element={<Home />} />
          <Route
            path="/accounts/*"
            element={
              <RemoteBoundary name="Accounts">
                <AccountsApp />
              </RemoteBoundary>
            }
          />
          <Route path="*" element={<p>Page not found.</p>} />
        </Routes>
      </main>
    </div>
  );
}
