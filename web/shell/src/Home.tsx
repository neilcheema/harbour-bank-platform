import { useState } from 'react';
import { useDispatch, useSelector } from 'react-redux';
import { customerSelected } from './sessionSlice';
import type { AppDispatch, RootState } from './store';

export function Home() {
  const dispatch = useDispatch<AppDispatch>();
  const customerId = useSelector((s: RootState) => s.session.customerId);
  const [draft, setDraft] = useState(customerId ?? '');

  return (
    <section className="card">
      <h1>Harbour Digital Banking</h1>
      <p>
        Demo portal. Paste the id of a customer created through the API (<code>POST /api/v1/customers</code>) to
        see their accounts.
      </p>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          dispatch(customerSelected(draft.trim() || null));
        }}
      >
        <label htmlFor="customer-id">Customer id</label>
        <input id="customer-id" value={draft} onChange={(e) => setDraft(e.target.value)} placeholder="UUID" />
        <button type="submit">Use this customer</button>
      </form>
      {customerId && <p>Signed in as customer <code>{customerId}</code>.</p>}
    </section>
  );
}
