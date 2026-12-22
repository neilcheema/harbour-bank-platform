import { Link } from 'react-router-dom';
import { errorMessage, formatMoney, isAuthenticated, login } from '@harbour/shared';
import { useGetBalanceQuery, useListAccountsQuery } from './accountsApi';

function BalanceCell({ accountId, currency }: { accountId: string; currency: string }) {
  const { data, isLoading } = useGetBalanceQuery(accountId);
  if (isLoading || !data) return <span>…</span>;
  return <strong>{formatMoney(data.balance, currency)}</strong>;
}

export function AccountList() {
  const signedIn = isAuthenticated();
  const { data, error, isLoading, refetch } = useListAccountsQuery(undefined, { skip: !signedIn });

  if (!signedIn)
    return (
      <div className="card">
        <p>Sign in to see your accounts.</p>
        <button type="button" onClick={() => void login()}>Sign in</button>
      </div>
    );
  // 404 means the user is signed in but has not created a customer profile yet.
  if (error && 'status' in error && error.status === 404)
    return <p className="card">Create your profile on the Home page first.</p>;
  if (isLoading) return <div className="skeleton" aria-busy="true" />;
  if (error)
    return (
      <div role="alert" className="card card--error">
        <p>{errorMessage(error)}</p>
        <button type="button" onClick={refetch}>Try again</button>
      </div>
    );
  if (!data?.length) return <p className="card">You have no accounts yet.</p>;

  return (
    <section>
      <h1>Your accounts</h1>
      <ul className="account-grid">
        {data.map((a) => (
          <li key={a.id} className="card">
            <Link to={a.id}>
              <span className="account-type">{a.type}</span>
              <span className="account-number">{a.accountNumber}</span>
            </Link>
            <BalanceCell accountId={a.id} currency={a.currency} />
            {a.status !== 'ACTIVE' && <span className="badge">{a.status}</span>}
          </li>
        ))}
      </ul>
    </section>
  );
}
