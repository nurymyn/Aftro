import type { ReactNode } from 'react';
import { Pressable, StyleSheet, Text, TextInput, View, type TextInputProps } from 'react-native';
import { languages, type Language } from './copy';

export const colors = {
  paper: '#FAF8F4', surface: '#FFFEFC', ink: '#241F1B', muted: '#68615B',
  line: '#E7E1D9', accent: '#FF682E', accentSoft: '#FFE6D9', dark: '#282321', error: '#A33420',
};

export const roomImages = {
  before: require('../.generated/room-before.jpg'),
  warm: require('../.generated/room-warm.jpg'),
  light: require('../.generated/room-light.jpg'),
};

export function Brand() {
  return (
    <View style={styles.brand}>
      <View style={styles.brandMark} importantForAccessibility="no-hide-descendants">
        <View style={[styles.brandStroke, styles.brandTop]} />
        <View style={[styles.brandStroke, styles.brandBottom]} />
      </View>
      <Text style={styles.wordmark}>Aftro</Text>
    </View>
  );
}

export function Button({ label, onPress, secondary, disabled, arrow }: {
  label: string; onPress: () => void; secondary?: boolean; disabled?: boolean; arrow?: boolean;
}) {
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={label} accessibilityState={{ disabled }}
      disabled={disabled} onPress={onPress}
      style={({ pressed }) => [styles.button, secondary && styles.secondary, pressed && styles.pressed, disabled && styles.faded]}>
      <Text style={styles.buttonText}>{label}</Text>
      {arrow && <Text accessible={false} style={styles.buttonArrow}>↗</Text>}
    </Pressable>
  );
}

export function Switcher<T extends string>({ options, value, onChange, disabled }: {
  options: readonly { id: T; name: string }[]; value: T; onChange: (value: T) => void; disabled?: boolean;
}) {
  return (
    <View style={styles.switcher}>
      {options.map((item) => (
        <Pressable key={item.id} accessibilityRole="button" accessibilityState={{ selected: item.id === value, disabled }}
          disabled={disabled} onPress={() => onChange(item.id)} style={[styles.option, item.id === value && styles.selected]}>
          <Text style={styles.optionText}>{item.name}</Text>
        </Pressable>
      ))}
    </View>
  );
}

export function LanguagePicker({ language, onChange }: { language: Language; onChange: (value: Language) => void }) {
  return <Switcher options={languages} value={language} onChange={onChange} />;
}

export function Field({ label, right, ...props }: TextInputProps & { label: string; right?: ReactNode }) {
  return (
    <View style={styles.field}>
      <Text style={styles.label}>{label}</Text>
      <View style={styles.inputBox}>
        <TextInput accessibilityLabel={label} placeholderTextColor={colors.muted} style={styles.input} {...props} />
        {right}
      </View>
    </View>
  );
}

export function Status({ children, error }: { children: ReactNode; error?: boolean }) {
  return <Text accessibilityLiveRegion="polite" style={[styles.status, error && styles.error]}>{children}</Text>;
}

export function ActionRow({ label, detail, image, onPress, disabled }: {
  label: string; detail?: string; image?: ReactNode; onPress: () => void; disabled?: boolean;
}) {
  return <Pressable accessibilityRole="button" accessibilityState={{ disabled }} disabled={disabled}
    onPress={onPress} style={({ pressed }) => [styles.actionRow, pressed && styles.pressed, disabled && styles.faded]}>
    {image}
    <View style={styles.actionText}>
      <Text style={layout.label}>{label}</Text>
      {detail && <Text style={layout.body}>{detail}</Text>}
    </View>
    <Text accessible={false} style={styles.chevron}>›</Text>
  </Pressable>;
}

export const layout = StyleSheet.create({
  screen: { backgroundColor: colors.paper, flex: 1 },
  scroll: { gap: 18, paddingHorizontal: 20, paddingTop: 16, paddingBottom: 28, width: '100%', maxWidth: 600, alignSelf: 'center' },
  title: { color: colors.ink, fontSize: 34, fontWeight: '700', letterSpacing: -1.3 },
  label: { color: colors.ink, fontSize: 16, fontWeight: '700' },
  body: { color: colors.muted, fontSize: 15, lineHeight: 22 },
  panel: { borderWidth: 1, borderColor: colors.line, backgroundColor: colors.surface, borderRadius: 18, padding: 16, gap: 13 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  link: { color: colors.ink, fontSize: 14, fontWeight: '700', textDecorationLine: 'underline' },
});

const styles = StyleSheet.create({
  brand: { flexDirection: 'row', alignItems: 'center', gap: 9 },
  brandMark: { width: 32, height: 32, borderRadius: 10, backgroundColor: colors.accent },
  brandStroke: { position: 'absolute', width: 14, height: 5, borderRadius: 4, backgroundColor: colors.ink, transform: [{ rotate: '10deg' }] },
  brandTop: { top: 9, left: 10 },
  brandBottom: { top: 17, left: 7 },
  wordmark: { color: colors.ink, fontWeight: '800', fontSize: 25, letterSpacing: -1.25 },
  button: { borderRadius: 15, backgroundColor: colors.accent, minHeight: 52, flexDirection: 'row', gap: 9,
    justifyContent: 'center', alignItems: 'center', paddingVertical: 10, paddingHorizontal: 15 },
  buttonText: { color: colors.ink, fontSize: 15, fontWeight: '700', textAlign: 'center', flexShrink: 1 },
  buttonArrow: { color: colors.ink, fontSize: 18, fontWeight: '600' },
  actionRow: { minHeight: 57, paddingHorizontal: 12, paddingVertical: 8, gap: 12, flexDirection: 'row',
    alignItems: 'center', borderWidth: 1, borderColor: colors.line, borderRadius: 15, backgroundColor: colors.surface },
  actionText: { flex: 1, gap: 2 },
  chevron: { color: colors.muted, fontSize: 25, includeFontPadding: false, paddingRight: 2 },
  secondary: { backgroundColor: colors.surface, borderWidth: 1, borderColor: colors.line },
  pressed: { opacity: 0.76 },
  faded: { opacity: 0.52 },
  switcher: { flexDirection: 'row', gap: 4, borderRadius: 14, padding: 4, backgroundColor: '#EEEAE4' },
  option: { flex: 1, minHeight: 44, alignItems: 'center', justifyContent: 'center', paddingHorizontal: 5, paddingVertical: 6, borderRadius: 10 },
  selected: { backgroundColor: colors.surface },
  optionText: { color: colors.ink, fontSize: 13, fontWeight: '700', textAlign: 'center' },
  field: { gap: 6 },
  label: { color: colors.ink, fontWeight: '600', fontSize: 14 },
  inputBox: { flexDirection: 'row', alignItems: 'center', borderRadius: 12, borderColor: colors.line, borderWidth: 1, backgroundColor: colors.paper, paddingHorizontal: 13 },
  input: { flex: 1, minHeight: 48, color: colors.ink, fontSize: 16, paddingVertical: 9 },
  status: { color: '#365a43', fontSize: 14, lineHeight: 20 },
  error: { color: colors.error },
});
