import { requireOptionalNativeModule } from 'expo';

type Labels = { hint: string; cancel: string; finish: string; walls: string };

export const roomScanner = requireOptionalNativeModule<{
  isSupported(): Promise<boolean>;
  startScan(labels: Labels): Promise<unknown>;
}>('AftroRoomScan');
