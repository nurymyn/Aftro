import Constants from 'expo-constants';
import { accountApiOrigin, createAccountApi } from './accountApi';

export const accountClient = createAccountApi(accountApiOrigin(
  process.env.EXPO_PUBLIC_AFTRO_API_URL,
  __DEV__ || process.env.EXPO_PUBLIC_AFTRO_API_URL === 'http://127.0.0.1:8001',
  Constants.expoConfig?.hostUri,
));
