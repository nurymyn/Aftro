import { Loading } from './Loading';
import { useRef, useState } from 'react';
import { Image, KeyboardAvoidingView, Platform, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { AccountApiError, type AccountApiIssue, type OnlineSession } from './accountApi';
import { accountClient as api } from './accountClient';
import { copy, type Language } from './copy';
import { maxPasswordLength, minPasswordLength, normalizeIdentifier, type AccountIdentity, type LocalAccount, type LoginMethod } from './credentials';
import { activateLocalAccount, cacheSharedAccount, findAlternateLocalAccount, findLocalAccount, verifyLocalPassword } from './localAccount';
import { Brand, Button, Field, LanguagePicker, Status, Switcher, colors, layout, roomImages } from './ui';

type AuthMode = 'login' | 'register';
type ErrorKey = AccountApiIssue | 'passwordMismatch' | 'accountUnavailable' | 'requiredFields';

export function AuthScreen({ account, language, onLanguage, onAuth, onOnlineAuth }: {
  account: LocalAccount | null; language: Language; onLanguage: (locale: Language) => void;
  onAuth: (account: LocalAccount, online?: OnlineSession) => void;
  onOnlineAuth: (identity: AccountIdentity, online: OnlineSession, cache: () => Promise<LocalAccount>) => void;
}) {
  const text = copy[language];
  const [mode, setMode] = useState<AuthMode>(account ? 'login' : 'register');
  const [method, setMethod] = useState<LoginMethod>(account?.method ?? 'email');
  const [identifier, setIdentifier] = useState('');
  const [name, setName] = useState('');
  const [password, setPassword] = useState('');
  const [confirmation, setConfirmation] = useState('');
  const [code, setCode] = useState('');
  const [codeSent, setCodeSent] = useState(false);
  const [showPassword, setShowPassword] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ErrorKey | null>(null);
  const submitting = useRef(false);
  const registering = mode === 'register';
  const phoneVerification = method === 'phone' && registering;
  const action = registering ? text.signUp : text.signIn;
  const modeOptions: { id: AuthMode; name: string }[] = [
    { id: 'login', name: text.signIn }, { id: 'register', name: text.signUp },
  ];

  function resetCode() {
    setCode('');
    setCodeSent(false);
    setError(null);
  }

  async function run(operation: () => Promise<void>) {
    if (submitting.current) return;
    submitting.current = true;
    setBusy(true);
    setError(null);
    try {
      await operation();
    } catch (failure) {
      setError(failure instanceof AccountApiError ? failure.issue : 'accountUnavailable');
    } finally {
      submitting.current = false;
      setBusy(false);
    }
  }

  async function requestPhoneCode() {
    const phone = normalizeIdentifier('phone', identifier);
    if (!phone) { setError('invalidLogin'); return; }
    await run(async () => {
      setCodeSent(false);
      await api.requestPhoneCode(phone);
      setCodeSent(true);
    });
  }

  async function submit() {
    if (!identifier.trim() || !password.length || (registering && (!name.trim() || !confirmation.length))) {
      setError('requiredFields');
      return;
    }
    const normalized = normalizeIdentifier(method, identifier);
    if (!normalized) { setError('invalidLogin'); return; }
    const length = Array.from(password).length;
    if (registering && (length < minPasswordLength || length > maxPasswordLength)) {
      setError('passwordLength');
      return;
    }
    if (registering && password !== confirmation) { setError('passwordMismatch'); return; }
    if (!length || length > maxPasswordLength) {
      setError('incorrectLogin');
      return;
    }
    if (phoneVerification && !/^\d{4,10}$/.test(code.trim())) { setError('invalidCode'); return; }

    await run(async () => {
      const credentials = { identifier: normalized, password, code: phoneVerification ? code.trim() : undefined,
        name: registering ? name.trim() : undefined };
      const existing = await findLocalAccount(method, normalized, account);
      const alternate = existing && await findAlternateLocalAccount(existing);
      const legacy = existing?.serverLinked ? alternate : existing;
      const shared = existing?.serverLinked ? existing : alternate;
      const promote = registering && !shared ? legacy : null;
      let verifiedLegacy = false;
      let online: OnlineSession;
      try {
        online = await api.authenticate(mode, credentials);
      } catch (failure) {
        if (!registering && failure instanceof AccountApiError) {
          const offline = failure.issue === 'apiUnavailable' || failure.issue === 'apiAddressMissing';
          for (const local of [existing, alternate]) {
            if (local && (offline || (failure.issue === 'incorrectLogin' && !local.serverLinked))
              && await verifyLocalPassword(local, password)) {
              onAuth(await activateLocalAccount(local, account));
              return;
            }
          }
        }
        if (!promote || !(failure instanceof AccountApiError) || failure.issue !== 'accountExists' ||
          !await verifyLocalPassword(promote, password)) throw failure;
        online = await api.authenticate('login', { identifier: normalized, password });
        verifiedLegacy = true;
      }
      if (promote && (verifiedLegacy || await verifyLocalPassword(promote, password))) {
        onAuth(await activateLocalAccount({ ...promote, serverLinked: true }, account), online);
        return;
      }
      // A new server account cannot inherit offline rooms without the offline password.
      const identity: AccountIdentity = { method, identifier, roomScope: shared?.roomScope ?? (legacy ? 'server' : undefined) };
      onOnlineAuth(identity, online, () => cacheSharedAccount(identity, password, account));
    });
  }

  return (
    <KeyboardAvoidingView style={layout.screen} behavior={Platform.OS === 'ios' ? 'padding' : undefined}>
      <ScrollView keyboardShouldPersistTaps="handled" contentContainerStyle={layout.scroll}>
        <Brand />
        <View style={styles.intro}>
          <View style={styles.heading}>
            <Text accessibilityRole="header" style={styles.title}>{action}</Text>
            <Text style={layout.body}>{registering ? text.registerAccount : text.sharedAccount}</Text>
          </View>
          <Image source={roomImages.warm} accessible={false} style={styles.tile} />
        </View>
        <View style={layout.panel}>
          <Switcher options={modeOptions} value={mode} onChange={(next) => {
            if (busy || next === mode) return;
            setMode(next);
            setPassword('');
            setConfirmation('');
            resetCode();
          }} />
          <Switcher options={[{ id: 'email', name: text.email }, { id: 'phone', name: text.phone }]}
            value={method} onChange={(next) => {
              if (busy || next === method) return;
              setMethod(next);
              setIdentifier('');
              resetCode();
            }} />
          {registering && <Field label={text.displayName} autoComplete="name" autoCapitalize="words"
            editable={!busy} value={name} maxLength={80} onChangeText={setName} />}
          <Field label={text[method]} placeholder={method === 'phone' ? '+7 700 000 00 00' : 'name@example.com'}
            autoCapitalize="none" autoCorrect={false}
            autoComplete={method === 'phone' ? 'tel' : 'email'}
            keyboardType={method === 'phone' ? 'phone-pad' : 'email-address'}
            editable={!busy} value={identifier} maxLength={254} onChangeText={(value) => {
              setIdentifier(value);
              resetCode();
            }} />
          <Field label={text.password} secureTextEntry={!showPassword} autoCapitalize="none" autoCorrect={false}
            autoComplete={mode === 'register' ? 'new-password' : 'current-password'}
            editable={!busy} value={password} maxLength={maxPasswordLength * 2} onChangeText={setPassword}
            right={<Pressable accessibilityRole="button" hitSlop={10} onPress={() => setShowPassword(!showPassword)}>
              <Text style={layout.link}>{showPassword ? text.hidePassword : text.showPassword}</Text>
            </Pressable>} />
          {mode === 'register' && <Field label={text.confirmPassword} secureTextEntry={!showPassword}
            autoCapitalize="none" autoCorrect={false} editable={!busy}
            value={confirmation} maxLength={maxPasswordLength * 2} onChangeText={setConfirmation} />}
          {phoneVerification && <>
            <Button label={text.sendCode} secondary disabled={busy} onPress={() => void requestPhoneCode()} />
            <Field label={text.smsCode} autoComplete="one-time-code" keyboardType="number-pad"
              editable={!busy} value={code} maxLength={10} onChangeText={setCode} />
            {codeSent && <Status>{text.codeSent}</Status>}
          </>}
          {error && <Status error>{text[error]}</Status>}
          <View>
            <Button label={busy ? text.checkingAccount : action} arrow disabled={busy} onPress={() => void submit()} />
            {busy && <View style={styles.progress}><Loading shape="line" label={text.checkingAccount} /></View>}
          </View>
        </View>
        <LanguagePicker language={language} onChange={onLanguage} />
      </ScrollView>
    </KeyboardAvoidingView>
  );
}

const styles = StyleSheet.create({
  progress: { position: 'absolute', left: 15, right: 15, bottom: 0 },
  intro: { flexDirection: 'row', alignItems: 'center', gap: 13 },
  tile: { width: '25%', maxWidth: 108, aspectRatio: 0.8, borderRadius: 16, backgroundColor: colors.accentSoft },
  heading: { flex: 1, gap: 6 },
  title: { ...layout.title, fontSize: 32 },
});
