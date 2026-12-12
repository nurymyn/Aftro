import { useEffect, useRef, useState, type ReactNode } from 'react';
import { AccessibilityInfo, Animated, AppState, Easing, StyleSheet, View } from 'react-native';
import Svg, { Defs, LinearGradient, Rect, Stop } from 'react-native-svg';
import { colors, layout } from './ui';

type Shape = 'account' | 'catalog' | 'detail' | 'render' | 'frame' | 'line';

function Block({ width = '100%', height = 14, round = 8 }: {
  width?: number | `${number}%`; height?: number; round?: number;
}) {
  return <View style={{ width, height, borderRadius: round, backgroundColor: '#EDE8E1' }} />;
}

function content(shape: Shape): ReactNode[] {
  const heading = <Block width="66%" height={31} />;
  const lines = <View style={s.stack}><Block width="88%" /><Block width="59%" /></View>;
  const field = <View style={s.stack}><Block width="42%" /><Block height={50} round={14} /></View>;
  if (shape === 'line') return [<View style={{ height: 6 }} />];
  if (shape === 'frame') return [<View style={s.fill} />];
  if (shape === 'account') return [
    <View style={s.row}><View style={s.column}>{heading}{lines}</View><Block width={82} height={82} round={18} /></View>,
    <Block height={50} round={15} />, field, field, <Block height={52} round={15} />,
  ];
  if (shape === 'catalog') return [
    <View style={s.card}>{field}{field}<Block height={52} round={14} /></View>,
    <Block width="36%" />,
    ...[65,54,78].map(width => <View style={s.card}>
      <Block width={`${width}%`} height={18} /><Block width="49%" />
    </View>),
  ];
  if (shape === 'detail') {
    const fact = <View style={s.column}><Block width="50%" /><Block height={19} width="72%" /></View>;
    return [heading, <View style={s.card}><View style={s.row}>{fact}{fact}</View>
      <View style={s.row}>{fact}{fact}</View></View>, <Block width="55%" height={20} />,
      ...[32,41].map(width => <View style={s.card}><Block width={`${width}%`} height={18} />{lines}</View>)];
  }
  return [<View style={s.picture} />, <Block width="52%" height={18} />, lines];
}

// One native animation clock per placeholder group, independent of the JS request.
export function Loading({ shape, label }: { shape: Shape; label: string }) {
  const [width, setWidth] = useState(0);
  const [reduce, setReduce] = useState<boolean | null>(null);
  const [active, setActive] = useState(AppState.currentState === 'active');
  const reveal = useRef(new Animated.Value(0)).current;
  const phase = useRef(new Animated.Value(0)).current;
  const blocks = content(shape);
  const count = blocks.length;
  const frame = shape === 'frame';
  const compact = shape === 'line';

  useEffect(() => {
    let current = true;
    const motion = AccessibilityInfo.addEventListener('reduceMotionChanged', value => {
      current = false;
      setReduce(value);
    });
    void AccessibilityInfo.isReduceMotionEnabled().then(value => {
      if (current) setReduce(value);
    }).catch(() => { if (current) setReduce(true); });
    const state = AppState.addEventListener('change', value => setActive(value === 'active'));
    return () => { current = false; motion.remove(); state.remove(); };
  }, []);

  useEffect(() => {
    if (reduce !== false || !active || !width) return;
    const enter = Animated.timing(reveal, { toValue: 1, duration: 160 + (count-1)*56,
      easing: Easing.linear, useNativeDriver: true, isInteraction: false });
    const sweep = Animated.loop(Animated.timing(phase, { toValue: 1, duration: 1450,
      easing: Easing.inOut(Easing.ease), useNativeDriver: true, isInteraction: false }));
    enter.start();
    sweep.start();
    return () => { enter.stop(); sweep.stop(); };
  }, [reduce, active, width, count, phase, reveal]);

  const beam = Math.max(70, width*.44);
  return <View accessible accessibilityRole="progressbar" accessibilityLabel={label}
    accessibilityState={{ busy: true }} pointerEvents="none" onLayout={e => setWidth(e.nativeEvent.layout.width)}
    style={[s.group, frame && s.frame, compact && s.line]}>
    {blocks.map((child, i) => <Animated.View key={i} style={[frame && s.fill,
      reduce !== true && count > 1 && { opacity: reveal.interpolate({
        inputRange: [i*56/(160+(count-1)*56), (i*56+160)/(160+(count-1)*56)],
        outputRange: [.38,1], extrapolate: 'clamp',
      }) }]}>
      {child}
    </Animated.View>)}
    {active && reduce === false && width > 0 && <Animated.View style={[s.beam, { width: beam,
      transform: [{ translateX: phase.interpolate({ inputRange: [0,1], outputRange: [-beam,width] }) }] }]}>
      <Svg width="100%" height="100%">
        <Defs><LinearGradient id="shine" x1="0%" x2="100%" y1="0%" y2="0%">
          <Stop offset="0" stopColor="#fff" stopOpacity={0} />
          <Stop offset=".5" stopColor="#fff" stopOpacity={compact ? .9 : .69} />
          <Stop offset="1" stopColor="#fff" stopOpacity={0} />
        </LinearGradient></Defs>
        <Rect width="100%" height="100%" fill="url(#shine)" />
      </Svg>
    </Animated.View>}
  </View>;
}

const s = StyleSheet.create({
  group: { width:'100%', gap:18, overflow:'hidden' },
  stack: { gap:9 },
  column: { flex:1, gap:10 },
  row: { flexDirection:'row', alignItems:'center', gap:16 },
  card: { ...layout.panel, gap:15 },
  picture: { width:'100%', aspectRatio:1.12, backgroundColor:'#EDE8E1', borderRadius:11 },
  frame: { ...StyleSheet.absoluteFill, backgroundColor:colors.paper },
  fill: { flex:1, backgroundColor:'#EDE8E1' },
  line: { borderRadius:6, backgroundColor:colors.accent },
  beam: { position:'absolute', top:0, bottom:0, left:0 },
});
