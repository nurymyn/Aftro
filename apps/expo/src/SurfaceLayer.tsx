import Svg, { Defs, G, LinearGradient, Path, Polygon, Stop } from 'react-native-svg';
import { livePalettes } from './liveCamera';
import { mix, project, type Corners, type XY } from './perspective';
import type { Finish } from './room';

const point = (p: XY) => p.x*1000 + ',' + p.y*1000;
const points = (ps: XY[]) => ps.map(point).join(' ');
const line = (...ps: XY[]) => 'M' + ps.map(point).join('L');

export function SurfaceLayer({ wall, finish, strong }: {
  wall: Corners; finish: Finish; strong: boolean;
}) {
  const palette = livePalettes[finish];
  if (!palette) return null;
  const [a,b,c,d] = wall;
  const { sides, ray, far } = project(wall);
  const [ceiling,right,floor,left] = sides;
  const boards = Array.from({ length: 19 }, (_,i) => mix(d,c,i/18));
  let seams = '', grain = '';
  for (let i = 1; i < boards.length; i++) {
    const p = boards[i-1], q = boards[i];
    seams += line(p,ray(p,far));
    for (let k = 0; k < 4; k++) {
      const u = mix(p,q,.1 + k*.23);
      grain += line(u,ray(mix(p,q,.14+k*.23),1.6),ray(u,far));
    }
    for (let t = 1.12+(i*7%5)*.13; t < Math.min(10,far); t *= 1.8) {
      seams += line(ray(p,t),ray(q,t));
    }
  }
  const base = (t: number) => {
    const l = mix(d,a,t), r = mix(c,b,t);
    return line(ray(l,far),l,r,ray(r,far));
  };
  const lights = line(ray(a,far),a,b,ray(b,far));
  return <Svg width="100%" height="100%" viewBox="0 0 1000 1000" preserveAspectRatio="none">
    <Defs>
      <LinearGradient id="day" x1="0%" y1="0%" x2="100%" y2="0%">
        <Stop offset="0" stopColor="#241507" stopOpacity={.32} />
        <Stop offset=".6" stopColor="#fff3d9" stopOpacity={.08} />
        <Stop offset="1" stopColor="#fffaf5" stopOpacity={.35} />
      </LinearGradient>
      <LinearGradient id="shade" gradientUnits="userSpaceOnUse" x1={0} y1={Math.min(c.y,d.y)*1000} x2={0} y2={1000}>
        <Stop offset="0" stopColor="#241509" stopOpacity={.48} />
        <Stop offset=".35" stopColor="#241509" stopOpacity={.04} />
        <Stop offset="1" stopColor="#fff6e4" stopOpacity={.16} />
      </LinearGradient>
    </Defs>
    <G opacity={strong ? .88 : .58}>
      <Polygon points={points(ceiling)} fill={palette.ceiling} />
      <Polygon points={points(left)} fill={palette.wall} />
      <Polygon points={points(right)} fill={palette.wall} />
      <Polygon points={points(wall)} fill={palette.wall} />
      <Polygon points={points(wall)} fill="url(#day)" />
      <Polygon points={points(left)} fill="#302315" opacity={.31} />
      <Polygon points={points(right)} fill="#fff7ed" opacity={.26} />
      <Polygon points={points(floor)} fill={palette.floor} />
      <Path d={grain} fill="none" stroke="#49311b" strokeWidth={1.5} opacity={.19} />
      <Path d={seams} fill="none" stroke="#37220f" strokeWidth={2} opacity={.55} />
      <Polygon points={points(floor)} fill="url(#shade)" />
      <Path d={base(0)} fill="none" stroke="#31251d" strokeWidth={8} opacity={.5} />
      <Path d={base(.016)} fill="none" stroke={palette.ceiling} strokeWidth={12} />
      <Path d={lights} fill="none" stroke="#ffcd7f" strokeWidth={23} opacity={.34} />
      <Path d={lights} fill="none" stroke="#fff9e5" strokeWidth={5} />
    </G>
  </Svg>;
}
