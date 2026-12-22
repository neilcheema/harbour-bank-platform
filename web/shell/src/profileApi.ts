import { baseApi, type CustomerProfile } from '@harbour/shared';

export interface RegisterRequest {
  fullName: string;
  email: string;
}

export const profileApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    // 404 until the signed-in user has created their customer profile.
    getMyProfile: build.query<CustomerProfile, void>({
      query: () => '/customers/me',
      providesTags: ['Profile'],
    }),
    // Creates the profile and links it to the caller's login (the API reads the identity from the token).
    registerProfile: build.mutation<CustomerProfile, RegisterRequest>({
      query: (body) => ({ url: '/customers', method: 'POST', body }),
      invalidatesTags: ['Profile'],
    }),
  }),
});

export const { useGetMyProfileQuery, useRegisterProfileMutation } = profileApi;
