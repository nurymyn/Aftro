import type { Dimensions, Finish, Point, Room, RoomOpening } from './room';

type Command = ({ type: 'set_dimensions' } & Dimensions)
  | { type: 'set_finish'; finish: Finish }
  | { type: 'set_outline'; outline: Point[] }
  | { type: 'add_opening' | 'remove_opening'; opening: RoomOpening };

function same(a: RoomOpening, b: RoomOpening) {
  return a.edge === b.edge && a.kind === b.kind && a.start === b.start && a.end === b.end
    && a.bottom === b.bottom && a.top === b.top;
}

export function assistantPlan(room: Room, commands: Command[]) {
  const plan = { ...room };
  for (const command of commands) {
    if (command.type === 'set_dimensions') {
      const { width, length, height } = command;
      if (![width, length, height].every(Number.isFinite) || width < .8 || width > 20 ||
        length < .8 || length > 20 || height < 1.8 || height > 6) throw Error();
      Object.assign(plan, { width, length, height });
    } else if (command.type === 'set_finish') {
      if (!['warm', 'light', 'before'].includes(command.finish)) throw Error();
      plan.finish = command.finish;
    } else {
      if (!plan.scan) throw Error();
      const layout = plan.scan.layout;
      const outline = command.type === 'set_outline' ? command.outline : layout?.outline;
      if (!Array.isArray(outline) || outline.length < 3 || outline.length > 32 ||
        !outline.every(p => Number.isFinite(p.x) && Number.isFinite(p.z))) throw Error();
      const openings = [...(layout?.openings ?? [])];
      if (command.type === 'add_opening') {
        const o = command.opening;
        if (!Number.isInteger(o.edge) || ![o.start, o.end, o.top, o.bottom].every(Number.isFinite)
          || !['door', 'window', 'opening'].includes(o.kind)) throw Error();
        openings.push(o);
      } else if (command.type === 'remove_opening') {
        const index = openings.findIndex(o => same(o, command.opening));
        if (index < 0) throw Error();
        openings.splice(index, 1);
      } else if (command.type !== 'set_outline') throw Error();
      plan.scan = { ...plan.scan, layout: { outline, openings } };
    }
  }
  return plan;
}
