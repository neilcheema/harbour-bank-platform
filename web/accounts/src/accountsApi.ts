import {
  baseApi,
  type Account,
  type Balance,
  type Direction,
  type MoneyMovementRequest,
  type MovementResponse,
  type PageResult,
  type Transaction,
} from '@harbour/shared';

export interface TransactionQuery {
  accountId: string;
  page: number;
  size: number;
  direction?: Direction;
}

export const accountsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    // The API returns the signed-in customer's own accounts; the client no longer says whose.
    listAccounts: build.query<Account[], void>({
      query: () => '/accounts',
      providesTags: ['Account'],
    }),
    getAccount: build.query<Account, string>({
      query: (id) => `/accounts/${id}`,
      providesTags: ['Account'],
    }),
    getBalance: build.query<Balance, string>({
      query: (id) => `/accounts/${id}/balance`,
      providesTags: ['Balance'],
    }),
    getTransactions: build.query<PageResult<Transaction>, TransactionQuery>({
      query: ({ accountId, ...params }) => ({ url: `/accounts/${accountId}/transactions`, params }),
      providesTags: ['Transactions'],
    }),
    deposit: build.mutation<MovementResponse, { accountId: string } & MoneyMovementRequest>({
      query: ({ accountId, ...body }) => ({ url: `/accounts/${accountId}/deposits`, method: 'POST', body }),
      // A deposit changes the balance and the history, so both cached queries refetch.
      invalidatesTags: ['Balance', 'Transactions'],
    }),
  }),
});

export const {
  useListAccountsQuery,
  useGetAccountQuery,
  useGetBalanceQuery,
  useGetTransactionsQuery,
  useDepositMutation,
} = accountsApi;
