import { useMemo, useRef, useState } from 'react';
import { Image, PanResponder, Pressable, StyleSheet, Text, View } from 'react-native';
import type { AppCopy } from './copy';
import { colors, roomImages } from './ui';

export function RoomCompare({ text }: { text: AppCopy }) {
  const [width, setWidth] = useState(0);
  const [split, setSplit] = useState(0.32);
  const widthRef = useRef(0);
  const splitRef = useRef(split);
  const dragStart = useRef(split);
  const height = width ? Math.min(362, Math.max(225, Math.round(width * 0.84))) : 280;

  function reveal(value: number) {
    const next = Math.max(0, Math.min(1, value));
    splitRef.current = next;
    setSplit(next);
  }

  const drag = useMemo(() => PanResponder.create({
    onMoveShouldSetPanResponder: (_, { dx, dy }) =>
      widthRef.current > 0 && Math.abs(dx) > 7 && Math.abs(dx) > Math.abs(dy) * 1.25,
    onPanResponderGrant: () => { dragStart.current = splitRef.current; },
    onPanResponderMove: (_, { dx }) => reveal(dragStart.current + dx / widthRef.current),
  }), []);

  return (
    <View style={[styles.imageFrame, { height }]} {...drag.panHandlers} onLayout={({ nativeEvent }) => {
      widthRef.current = nativeEvent.layout.width;
      setWidth(nativeEvent.layout.width);
    }}>
      <Image accessible={false} source={roomImages.warm} style={styles.after} />
      {width > 0 && <View pointerEvents="none" style={[styles.before, { width: split * width }]}>
        <Image accessible={false} source={roomImages.before} style={{ width, height }} />
      </View>}
      {width > 0 && <View pointerEvents="none" style={[styles.divider, {
        left: split * width, opacity: split > 0 && split < 1 ? 1 : 0,
      }]} />}
      <View style={styles.labels} pointerEvents="box-none">
        <Pressable accessibilityRole="button" onPress={() => reveal(1)} style={styles.chip}>
          <Text style={styles.chipText}>{text.before}</Text>
        </Pressable>
        <Pressable accessibilityRole="button" onPress={() => reveal(0)} style={styles.chip}>
          <Text style={styles.chipText}>{text.after}</Text>
        </Pressable>
      </View>
      {width > 0 && <View pointerEvents="none" accessible accessibilityRole="adjustable"
        accessibilityLabel={text.comparePhoto} accessibilityValue={{ min: 0, max: 100, now: Math.round(split * 100) }}
        accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
        onAccessibilityAction={({ nativeEvent }) => reveal(splitRef.current + (nativeEvent.actionName === 'increment' ? 0.15 : -0.15))}
        style={[styles.handle, { left: Math.max(22, Math.min(width - 22, split * width)) }]}>
        <Text accessible={false} style={styles.handleText}>‹  ›</Text>
      </View>}
    </View>
  );
}

const styles = StyleSheet.create({
  imageFrame: { borderRadius: 23, overflow: 'hidden', backgroundColor: '#C9B6A3' },
  after: { ...StyleSheet.absoluteFill, width: '100%', height: '100%' },
  before: { position: 'absolute', top: 0, bottom: 0, left: 0, overflow: 'hidden' },
  labels: { position: 'absolute', top: 9, left: 10, right: 10, flexDirection: 'row', justifyContent: 'space-between', gap: 6 },
  chip: { borderRadius: 24, minHeight: 44, flexShrink: 1, justifyContent: 'center',
    paddingVertical: 6, paddingHorizontal: 12, backgroundColor: 'rgba(36,31,27,0.86)' },
  chipText: { color: colors.surface, fontSize: 12, fontWeight: '700', textAlign: 'center' },
  divider: { position: 'absolute', top: 0, bottom: 0, width: 2, marginLeft: -1, backgroundColor: colors.surface },
  handle: { position: 'absolute', top: '50%', marginTop: -20, marginLeft: -20, width: 40, height: 40,
    borderWidth: 1, borderColor: colors.line, borderRadius: 20, backgroundColor: colors.surface,
    justifyContent: 'center', alignItems: 'center' },
  handleText: { color: colors.ink, fontWeight: '700', fontSize: 20, includeFontPadding: false },
});
