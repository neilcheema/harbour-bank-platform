import { Link } from 'react-router-dom';
import { useSelector } from 'react-redux';
import { errorMessage, formatMoney } from '@harbour/shared';
import { useGetBalanceQuery, useListAccountsQuery } from './accountsApi';

// The remote only needs one field from the shell's store, so it declares just that.
type WithSession = { session: { customerId: string | null } };

function BalanceCell({ accountId, currency }: { accountId: string; currency: string }) {
  const { data, isLoading } = useGetBalanceQuery(accountId);
  if (isLoading || !data) return <span>…</span>;
  return <strong>{formatMoney(data.balance, currency)}</strong>;
}

export function AccountList() {
  const customerId = useSelector((s: WithSession) => s.session.customerId);
  const { data, error, isLoading, refetch } = useListAccountsQuery(customerId ?? '', { skip: !customerId });

  if (!customerId) return <p className="card">Choose a customer on the Home page first.</p>;
  if (isLoading) return <div className="skeleton" aria-busy="true" />;
  if (error)
    return (
      <div role="alert" className="card card--error">
        <p>{errorMessage(error)}</p>
        <button type="button" onClick={refetch}>Try again</button>
      </div>
    );
  if (!data?.length) return <p className="card">This customer has no accounts yet.</p>;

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
