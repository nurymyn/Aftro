import Constants from 'expo-constants';
import { accountApiOrigin, createAccountApi } from './accountApi';

export const accountOrigin = accountApiOrigin(
  process.env.EXPO_PUBLIC_AFTRO_API_URL,
  __DEV__,
  Constants.expoConfig?.hostUri,
);
export const accountClient = createAccountApi(accountOrigin);
