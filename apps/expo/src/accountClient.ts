import Constants from 'expo-constants';
import { accountApiOrigin, createAccountApi } from './accountApi';

export const accountClient = createAccountApi(accountApiOrigin(
  process.env.EXPO_PUBLIC_AFTRO_API_URL,
  __DEV__,
  Constants.expoConfig?.hostUri,
));
