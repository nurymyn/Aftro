import { requireOptionalNativeModule } from 'expo';

type Labels = { hint: string; cancel: string; finish: string; walls: string } | {
  mode: 'corners'; findFloor: string; corner: string; miss: string; lost: string; stopped: string;
  invalidEdge: string; invalidPlan: string; limit: string; cancel: string; undo: string; finish: string;
};

export const roomScanner = requireOptionalNativeModule<{
  logRoomPut?(result: string): void;
  startWallPaint?(): Promise<void>;
  isSupported(): Promise<boolean>;
  startScan(labels: Labels): Promise<unknown>;
  /** Missing in development builds made before the live camera was added. */
  isLiveSupported?(): Promise<boolean>;
  /** Opens the live AR camera with a JSON config from liveConfig(); resolves with JSON or null. */
  startLive?(config: string): Promise<unknown>;
}>('AftroRoomScan');
