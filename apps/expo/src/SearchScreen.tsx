import { useState } from 'react';
import { Image, ScrollView, StyleSheet, Text } from 'react-native';
import type { AppCopy, Language } from './copy';
import type { SavedRoom } from './localRoom';
import type { Finish } from './room';
import { ActionRow, Field, Status, colors, layout, roomImages } from './ui';

export function SearchScreen({ lastRoom, language, text, onSaved, onSample }: {
  lastRoom: SavedRoom | null; language: Language; text: AppCopy; onSaved: (room: SavedRoom) => void; onSample: (finish: Finish) => void;
}) {
  const [query, setQuery] = useState('');
  const normalize = (value: string) => value.normalize('NFKC').toLocaleLowerCase(language);
  const needle = normalize(query).trim();
  const finishes: Finish[] = ['before', 'warm', 'light'];
  const matches = finishes.filter((finish) => normalize(`${text.sample} ${text[finish]} ${finish}`).includes(needle));
  const sizes = lastRoom ? `${lastRoom.width} × ${lastRoom.length} ${text.meters}` : '';
  const savedMatches = lastRoom && normalize(`${text.recent} ${text[lastRoom.finish]} ${sizes}`).includes(needle);

  return <ScrollView contentContainerStyle={layout.scroll} keyboardShouldPersistTaps="handled">
    <Text accessibilityRole="header" style={layout.title}>{text.search}</Text>
    <Field label={text.searchRooms} returnKeyType="search" autoCorrect={false} value={query} onChangeText={setQuery} maxLength={100} />
    {savedMatches && <ActionRow label={text.recent} detail={sizes} onPress={() => onSaved(lastRoom)}
      image={<Image accessible={false} source={roomImages[lastRoom.finish]} style={styles.thumbnail} />} />}
    {matches.map((finish) => <ActionRow key={finish} label={text[finish]} detail={text.sample}
      onPress={() => onSample(finish)} image={<Image accessible={false} source={roomImages[finish]} style={styles.thumbnail} />} />)}
    {!savedMatches && matches.length === 0 && <Status>{text.noMatches}</Status>}
  </ScrollView>;
}

const styles = StyleSheet.create({
  thumbnail: { width: 52, height: 48, borderRadius: 9, backgroundColor: colors.accentSoft },
});
