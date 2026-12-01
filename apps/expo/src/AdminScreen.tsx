import { useEffect, useState } from 'react';
import { Alert, ScrollView, StyleSheet, Text, View } from 'react-native';
import { AccountApiError, type AccountApiIssue, type AdminUser, type OnlineSession } from './accountApi';
import { accountClient } from './accountClient';
import type { AppCopy, Language } from './copy';
import { Button, Field, Status, colors, layout } from './ui';

export function AdminScreen({ session, text, language }: { session: OnlineSession; text: AppCopy; language: Language }) {
  const [search, setSearch] = useState('');
  const [requested, setRequested] = useState({ query: '', revision: 0 });
  const [users, setUsers] = useState<AdminUser[]>([]);
  const [next, setNext] = useState<number | null>(null);
  const [busy, setBusy] = useState(true);
  const [updating, setUpdating] = useState<number | null>(null);
  const [error, setError] = useState<AccountApiIssue | null>(null);
  const format = new Intl.NumberFormat(language, { maximumFractionDigits: 2 });

  useEffect(() => {
    let active = true;
    void accountClient.users(session.accessToken, requested.query, 0).then((result) => {
      if (!active) return;
      setUsers(result.users);
      setNext(result.next);
    }).catch((failure) => {
      if (active) setError(failure instanceof AccountApiError ? failure.issue : 'apiUnavailable');
    }).finally(() => { if (active) setBusy(false); });
    return () => { active = false; };
  }, [requested, session.accessToken]);

  function submitSearch() {
    if (busy || updating !== null) return;
    setUsers([]);
    setNext(null);
    setError(null);
    setBusy(true);
    setRequested((current) => ({ query: search.trim(), revision: current.revision + 1 }));
  }

  async function more() {
    if (busy || next === null) return;
    setBusy(true);
    setError(null);
    try {
      const result = await accountClient.users(session.accessToken, requested.query, next);
      setUsers((items) => [...items, ...result.users]);
      setNext(result.next);
    } catch (failure) {
      const issue = failure instanceof AccountApiError ? failure.issue : 'apiUnavailable';
      setError(issue);
      if (issue === 'permissionDenied' || issue === 'sessionExpired') {
        setUsers([]);
        setNext(null);
      }
    } finally {
      setBusy(false);
    }
  }

  function changeRole(user: AdminUser) {
    const role = user.role === 'admin' ? 'user' : 'admin';
    Alert.alert(text.changeRole, `${user.name} · ${role === 'admin' ? text.adminRole : text.userRole}\n${text.roleConfirm}`, [
      { text: text.autoScanCancel, style: 'cancel' },
      { text: text.changeRole, onPress: () => void updateRole() },
    ]);
    async function updateRole() {
      setUpdating(user.id);
      setError(null);
      try {
        const profile = await accountClient.setRole(session.accessToken, user.id, role);
        setUsers((rows) => rows.map((row) => row.id === profile.id ? { ...row, ...profile } : row));
      } catch (failure) {
        const issue = failure instanceof AccountApiError ? failure.issue : 'apiUnavailable';
        setError(issue);
        if (issue === 'permissionDenied' || issue === 'sessionExpired') {
          setUsers([]);
          setNext(null);
        }
      } finally {
        setUpdating(null);
      }
    }
  }

  return <ScrollView contentContainerStyle={layout.scroll} keyboardShouldPersistTaps="handled">
    <Text accessibilityRole="header" style={layout.title}>{text.usersTitle}</Text>
    <Field label={text.searchUsers} autoCapitalize="none" autoCorrect={false} maxLength={80} returnKeyType="search"
      value={search} onChangeText={setSearch} onSubmitEditing={submitSearch} />
    <Button label={text.search} onPress={submitSearch} secondary disabled={busy || updating !== null} />
    {error && <Status error>{text[error]}</Status>}
    {busy && <Status>{text.checkingAccount}</Status>}
    {!busy && !error && users.length === 0 && <Status>{text.noMatches}</Status>}
    {users.map((user) => <View key={user.id} style={layout.panel}>
      <View style={styles.heading}>
        <Text style={styles.name}>{user.name}</Text>
        <Text style={styles.role}>{user.role === 'admin' ? text.adminRole : text.userRole}</Text>
      </View>
      <Text selectable style={layout.body}>{user.identifier} · #{user.id}</Text>
      <Text style={layout.body}>{user.room
        ? `${text[user.room.finish]} · ${format.format(user.room.width)} × ${format.format(user.room.length)} × ${format.format(user.room.height)} ${text.meters}`
        : text.emptyRooms}</Text>
      {user.id !== session.id && <Button label={text.changeRole} secondary onPress={() => changeRole(user)}
        disabled={busy || updating !== null} />}
    </View>)}
    {next !== null && <Button label={text.moreUsers} secondary disabled={busy || updating !== null} onPress={() => void more()} />}
  </ScrollView>;
}

const styles = StyleSheet.create({
  heading: { flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: 8 },
  name: { ...layout.label, flexGrow: 1, flexShrink: 1 },
  role: { color: colors.ink, backgroundColor: colors.accentSoft, borderRadius: 8, paddingHorizontal: 8,
    paddingVertical: 4, fontSize: 12, fontWeight: '700' },
});
