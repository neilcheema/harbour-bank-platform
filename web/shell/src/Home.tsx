import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { currentUser, errorMessage, isAuthenticated, login } from '@harbour/shared';
import { useGetMyProfileQuery, useRegisterProfileMutation } from './profileApi';

export function Home() {
  if (!isAuthenticated()) return <SignedOut />;
  const user = currentUser();
  // Only customers have a profile and accounts. Staff roles are for the API (audit trail, back office).
  if (!user?.roles.includes('CUSTOMER')) {
    return (
      <section className="card">
        <h1>Harbour Digital Banking</h1>
        <p>
          Signed in as <strong>{user?.username}</strong> ({user?.roles.join(', ') || 'no role'}). This portal is
          for customers. Staff use the API directly (for example <code>GET /api/v1/audit-events</code>).
        </p>
      </section>
    );
  }
  return <CustomerHome />;
}

function SignedOut() {
  return (
    <section className="card">
      <h1>Harbour Digital Banking</h1>
      <p>Sign in to see your accounts. You sign in on Harbour's identity server, never in this page.</p>
      <button type="button" onClick={() => void login()}>
        Sign in
      </button>
      <p className="hint">Demo users (dev only): alice / alice-dev-only, bob / bob-dev-only</p>
    </section>
  );
}

function CustomerHome() {
  const { data: profile, error, isLoading } = useGetMyProfileQuery();

  if (isLoading) return <div className="skeleton" aria-busy="true" />;
  if (profile) {
    return (
      <section className="card">
        <h1>Welcome, {profile.fullName}</h1>
        <p>
          <Link to="/accounts">See your accounts</Link>
        </p>
      </section>
    );
  }
  // 404 is the normal "first visit" answer. Anything else is a real problem.
  if (error && 'status' in error && error.status === 404) return <Onboarding />;
  return (
    <p role="alert" className="card card--error">
      {errorMessage(error)}
    </p>
  );
}

/** First sign-in: the user creates their customer profile. The API links it to their login. */
function Onboarding() {
  const user = currentUser();
  const [fullName, setFullName] = useState(user?.name ?? '');
  const [email, setEmail] = useState(user?.email ?? '');
  const [register, { isLoading, error }] = useRegisterProfileMutation();

  const submit = (e: FormEvent) => {
    e.preventDefault();
    void register({ fullName: fullName.trim(), email: email.trim() });
  };

  return (
    <section className="card">
      <h1>Welcome to Harbour</h1>
      <p>Tell us a little about you to open your profile.</p>
      <form onSubmit={submit}>
        <label htmlFor="full-name">Full name</label>
        <input id="full-name" value={fullName} onChange={(e) => setFullName(e.target.value)} required />
        <label htmlFor="email">Email</label>
        <input id="email" type="email" value={email} onChange={(e) => setEmail(e.target.value)} required />
        <button type="submit" disabled={isLoading}>
          Create my profile
        </button>
      </form>
      {error && (
        <p role="alert" className="card--error">
          {errorMessage(error)}
        </p>
      )}
    </section>
  );
}
