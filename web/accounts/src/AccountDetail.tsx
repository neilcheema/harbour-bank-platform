import { useState, type FormEvent } from 'react';
import { Link, useParams } from 'react-router-dom';
import { errorMessage, formatDateTime, formatMoney, type Direction } from '@harbour/shared';
import {
  useDepositMutation,
  useGetAccountQuery,
  useGetBalanceQuery,
  useGetTransactionsQuery,
} from './accountsApi';

const PAGE_SIZE = 10;

export function AccountDetail() {
  const { accountId = '' } = useParams();
  const [page, setPage] = useState(0);
  const [direction, setDirection] = useState<Direction | ''>('');

  const account = useGetAccountQuery(accountId);
  const balance = useGetBalanceQuery(accountId);
  const txns = useGetTransactionsQuery({
    accountId,
    page,
    size: PAGE_SIZE,
    direction: direction || undefined,
  });

  if (account.isLoading) return <div className="skeleton" aria-busy="true" />;
  if (account.error) return <p role="alert" className="card card--error">{errorMessage(account.error)}</p>;
  if (!account.data) return null;

  const { currency } = account.data;

  return (
    <section>
      <p><Link to="..">← All accounts</Link></p>
      <div className="card">
        <h1>{account.data.type} {account.data.accountNumber}</h1>
        <p className="balance">{balance.data ? formatMoney(balance.data.balance, currency) : '…'}</p>
        <DepositForm accountId={accountId} disabled={account.data.status !== 'ACTIVE'} />
      </div>

      <div className="card">
        <h2>Transactions</h2>
        <label htmlFor="direction">Show</label>
        <select
          id="direction"
          value={direction}
          onChange={(e) => {
            setDirection(e.target.value as Direction | '');
            setPage(0);
          }}
        >
          <option value="">All</option>
          <option value="CREDIT">Money in</option>
          <option value="DEBIT">Money out</option>
        </select>

        {txns.isLoading && <div className="skeleton" aria-busy="true" />}
        {txns.error && <p role="alert">{errorMessage(txns.error)}</p>}
        {txns.data && (
          <>
            <ul className="txn-list">
              {txns.data.items.map((t) => (
                <li key={t.entryId} className={t.direction === 'CREDIT' ? 'in' : 'out'}>
                  <span>
                    {t.description ?? (t.direction === 'CREDIT' ? 'Deposit' : 'Withdrawal')}
                    <small>{formatDateTime(t.postedAt)}</small>
                  </span>
                  <span>
                    {t.direction === 'CREDIT' ? '+' : '−'}
                    {formatMoney(t.amount, t.currency)}
                    <small>Balance {formatMoney(t.balanceAfter, t.currency)}</small>
                  </span>
                </li>
              ))}
              {txns.data.items.length === 0 && <li>No transactions.</li>}
            </ul>
            <div className="pager">
              <button type="button" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button>
              <span>Page {page + 1} of {Math.max(txns.data.totalPages, 1)}</span>
              <button type="button" disabled={page + 1 >= txns.data.totalPages} onClick={() => setPage(page + 1)}>Next</button>
            </div>
          </>
        )}
      </div>
    </section>
  );
}

function DepositForm({ accountId, disabled }: { accountId: string; disabled: boolean }) {
  const [amount, setAmount] = useState('');
  const [deposit, { isLoading, error }] = useDepositMutation();

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    const value = Number(amount);
    // The API rejects more than two decimals; catch the obvious case before the round trip.
    if (!Number.isFinite(value) || value < 0.01 || Math.round(value * 100) !== value * 100) return;
    const result = await deposit({ accountId, amount: value, description: 'Deposit from web' });
    if ('data' in result) setAmount('');
  }

  return (
    <form onSubmit={onSubmit}>
      <label htmlFor="amount">Deposit amount</label>
      <input id="amount" inputMode="decimal" value={amount} disabled={disabled} onChange={(e) => setAmount(e.target.value)} />
      <button type="submit" disabled={disabled || isLoading}>{isLoading ? 'Depositing…' : 'Deposit'}</button>
      {error && <p role="alert">{errorMessage(error)}</p>}
    </form>
  );
}
