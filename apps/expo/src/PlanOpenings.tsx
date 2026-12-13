import { ScrollView, Text, View } from 'react-native';
import type { AppCopy } from './copy';
import { edgeLength, type OpeningDraft } from './cornerRoom';
import type { Point } from './room';
import { Button, Field, Switcher, layout } from './ui';

export function PlanOpenings({ text, outline, drafts, onChange }: {
  text: AppCopy;
  outline: Point[];
  drafts: OpeningDraft[];
  onChange: (drafts: OpeningDraft[]) => void;
}) {
  const fields = [
    ['offset', text.planOffset], ['width', text.width],
    ['height', text.planOpeningHeight], ['bottom', text.planBottom],
  ] as const;
  return (
    <View style={layout.panel}>
      <Text style={layout.label}>{text.planOpenings}</Text>
      {drafts.length > 0 && <Text style={layout.body}>{text.planWallHelp}</Text>}
      {drafts.map((draft, index) => {
        function change(update: Partial<OpeningDraft>) {
          onChange(drafts.map((item, i) => i === index ? { ...item, ...update } : item));
        }
        return (
          <View key={index} style={layout.panel}>
            <Text style={layout.label}>{text.planOpening} {index + 1}</Text>
            <ScrollView horizontal keyboardShouldPersistTaps="handled" contentContainerStyle={layout.row}>
              {outline.map((_, edge) => (
                <Button key={edge} secondary={edge !== draft.edge} onPress={() => change({ edge })}
                  label={text.planWall + ' ' + (edge + 1) + ' · ' + edgeLength(outline, edge).toFixed(2) + ' ' + text.meters} />
              ))}
            </ScrollView>
            <Switcher options={[
              { id: 'door', name: text.planDoor }, { id: 'window', name: text.planWindow },
              { id: 'opening', name: text.planOpening },
            ] as const} value={draft.kind} onChange={(kind) => change({ kind })} />
            {fields.map(([key, label]) => (
              <Field key={key} label={label + ' · ' + text.meters} keyboardType="decimal-pad"
                value={draft[key]} maxLength={6} onChangeText={(value) => change({ [key]: value })} />
            ))}
            <Button secondary label={text.planRemove} onPress={() => onChange(drafts.filter((_, i) => i !== index))} />
          </View>
        );
      })}
      <Button secondary label={text.planAdd} disabled={drafts.length >= 96} onPress={() => onChange([
        ...drafts, { edge: 0, kind: 'door', offset: '', width: '', height: '', bottom: '0' },
      ])} />
    </View>
  );
}
