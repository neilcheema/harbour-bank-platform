import { Route, Routes } from 'react-router-dom';
import { AccountList } from './AccountList';
import { AccountDetail } from './AccountDetail';
import './accounts.css';

/** The module the shell loads. It owns everything under /accounts/*. */
export default function AccountsApp() {
  return (
    <Routes>
      <Route index element={<AccountList />} />
      <Route path=":accountId" element={<AccountDetail />} />
    </Routes>
  );
}
