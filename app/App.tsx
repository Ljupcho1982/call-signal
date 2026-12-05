import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Alert,
  AppState,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { StatusBar } from 'expo-status-bar';
import AsyncStorage from '@react-native-async-storage/async-storage';
import * as CallSignal from './modules/call-signal';
import {
  Codebook,
  DEFAULT_CODEBOOK,
  codebookToText,
  decodePattern,
  formatDuration,
  textToCodebook,
  textToPattern,
} from './src/codec';

type Tab = 'send' | 'receive' | 'settings';

const K_NUMBER = 'partnerNumber';
const K_CODEBOOK = 'codebook';

// Must match SenderTiming defaults in SenderPlan.kt (+1.5 s settle after each call).
function estimateMs(pattern: string): number {
  const groups = pattern.split('|').filter(Boolean);
  let ms = 0;
  groups.forEach((g, gi) => {
    [...g].forEach((s, si) => {
      ms += (s === '.' ? 7000 : 17000) + 1500;
      const lastInGroup = si === g.length - 1;
      if (!(lastInGroup && gi === groups.length - 1)) ms += lastInGroup ? 28000 : 5000;
    });
  });
  return ms;
}

export default function App() {
  const [tab, setTab] = useState<Tab>('send');
  const [number, setNumber] = useState('');
  const [codebook, setCodebook] = useState<Codebook>(DEFAULT_CODEBOOK);

  useEffect(() => {
    (async () => {
      const n = await AsyncStorage.getItem(K_NUMBER);
      const cb = await AsyncStorage.getItem(K_CODEBOOK);
      const book: Codebook = cb ? JSON.parse(cb) : DEFAULT_CODEBOOK;
      if (n) setNumber(n);
      setCodebook(book);
      CallSignal.configure(n || null, book);
    })();
  }, []);

  const save = useCallback(async (n: string, cb: Codebook) => {
    setNumber(n);
    setCodebook(cb);
    await AsyncStorage.setItem(K_NUMBER, n);
    await AsyncStorage.setItem(K_CODEBOOK, JSON.stringify(cb));
    // receiver: only calls from the partner count, decoded with the same codebook
    CallSignal.configure(n || null, cb);
  }, []);

  return (
    <View style={s.root}>
      <StatusBar style="light" />
      <View style={s.header}>
        <Text style={s.title}>Call Signal</Text>
        <Text style={s.subtitle}>{number ? `Партнер: ${number}` : 'Внеси број во Поставки'}</Text>
      </View>
      <View style={s.tabs}>
        {(
          [
            ['send', 'Испрати'],
            ['receive', 'Прими'],
            ['settings', 'Поставки'],
          ] as const
        ).map(([k, label]) => (
          <Pressable key={k} onPress={() => setTab(k)} style={[s.tab, tab === k && s.tabOn]}>
            <Text style={[s.tabText, tab === k && s.tabTextOn]}>{label}</Text>
          </Pressable>
        ))}
      </View>
      <ScrollView contentContainerStyle={s.body} keyboardShouldPersistTaps="handled">
        {tab === 'send' && <SendTab number={number} codebook={codebook} />}
        {tab === 'receive' && <ReceiveTab />}
        {tab === 'settings' && <SettingsTab number={number} codebook={codebook} onSave={save} />}
      </ScrollView>
    </View>
  );
}

// ---- send ------------------------------------------------------------------------

function SendTab({ number, codebook }: { number: string; codebook: Codebook }) {
  const [text, setText] = useState('');
  const [progress, setProgress] = useState<CallSignal.SendProgress | null>(null);
  const [sending, setSending] = useState(false);

  useEffect(() => {
    setSending(CallSignal.isSending());
    const sub = CallSignal.addSendProgressListener((p) => {
      setProgress(p);
      setSending(p.status === 'calling' || p.status === 'waiting');
    });
    return () => sub.remove();
  }, []);

  const start = async (pattern: string) => {
    if (!number) return Alert.alert('Нема број', 'Внеси го бројот на партнерот во Поставки.');
    if (!pattern) return Alert.alert('Празна порака', 'Нема што да се испрати.');
    const ok = await CallSignal.requestSenderPermissions();
    if (!ok) return Alert.alert('Потребни дозволи', 'Дозволи „Телефон“ (повици) за апликацијата.');
    Alert.alert(
      'Испрати?',
      `${pattern.split('|').join(' ')}\nПриемникот ќе прочита: ${decodePattern(pattern, codebook)}\nТрае околу ${formatDuration(estimateMs(pattern))}. Не одговарај на повиците.`,
      [
        { text: 'Откажи', style: 'cancel' },
        {
          text: 'Испрати',
          onPress: () => {
            setProgress(null);
            setSending(true);
            CallSignal.send(number, pattern);
          },
        },
      ],
    );
  };

  const freePattern = useMemo(() => textToPattern(text), [text]);

  return (
    <View>
      {sending || progress ? (
        <View style={s.card}>
          <Text style={s.cardTitle}>{sending ? 'Се праќа…' : 'Статус'}</Text>
          <Text style={s.mono}>
            {progress
              ? `${statusLabel(progress.status)}  ${Math.max(progress.done, 0)}/${progress.total}${progress.symbol ? `  (${progress.symbol})` : ''}`
              : 'Започнува…'}
          </Text>
          {sending && (
            <Pressable style={[s.btn, s.btnDanger]} onPress={() => CallSignal.stopSending()}>
              <Text style={s.btnText}>Стоп</Text>
            </Pressable>
          )}
        </View>
      ) : null}

      <Text style={s.h2}>Брзи пораки</Text>
      {Object.entries(codebook).map(([pattern, msg]) => (
        <Pressable
          key={pattern}
          style={s.quick}
          disabled={sending}
          onPress={() => start(pattern)}
        >
          <Text style={s.quickText}>{msg}</Text>
          <Text style={s.quickPattern}>
            {pattern.split('|').join(' ')} · {formatDuration(estimateMs(pattern))}
          </Text>
        </Pressable>
      ))}

      <Text style={s.h2}>Слободен текст (Morse)</Text>
      <TextInput
        style={s.input}
        value={text}
        onChangeText={setText}
        placeholder="пр. SOS"
        placeholderTextColor="#7a8699"
        autoCapitalize="characters"
      />
      {freePattern ? (
        <Text style={s.hint}>
          {freePattern.split('|').join(' ')}
          {'\n'}Приемникот ќе прочита: {decodePattern(freePattern, codebook)}
          {'\n'}Трае околу {formatDuration(estimateMs(freePattern))}
        </Text>
      ) : null}
      <Pressable
        style={[s.btn, (!freePattern || sending) && s.btnOff]}
        disabled={!freePattern || sending}
        onPress={() => start(freePattern)}
      >
        <Text style={s.btnText}>Испрати текст</Text>
      </Pressable>
      <Text style={s.note}>
        Секој симбол е еден повик што сам се прекинува: кратко (~7 с) = точка, долго (~17 с) =
        цртичка. Ако телефонот има две SIM картички, постави стандардна SIM за повици.
      </Text>
    </View>
  );
}

function statusLabel(st: string) {
  if (st === 'calling') return 'Ѕвонам';
  if (st === 'waiting') return 'Пауза';
  if (st === 'done') return 'Готово ✓';
  if (st === 'stopped') return 'Прекинато';
  return st.replace(/^error: /, 'Грешка: ');
}

// ---- receive ---------------------------------------------------------------------

type HistoryItem = CallSignal.Signal;

function ReceiveTab() {
  const [history, setHistory] = useState<HistoryItem[]>([]);
  const [pending, setPending] = useState<ReturnType<typeof CallSignal.pendingRings>>([]);
  const [granted, setGranted] = useState<boolean | null>(null);

  const refresh = useCallback(() => {
    CallSignal.flushNow();
    setHistory([...CallSignal.history()].reverse());
    setPending(CallSignal.pendingRings());
  }, []);

  useEffect(() => {
    refresh();
    const sub = CallSignal.addSignalListener(refresh);
    const app = AppState.addEventListener('change', (st) => st === 'active' && refresh());
    const timer = setInterval(refresh, 5000);
    return () => {
      sub.remove();
      app.remove();
      clearInterval(timer);
    };
  }, [refresh]);

  return (
    <View>
      <Pressable
        style={[s.btn, granted && s.btnOk]}
        onPress={async () => setGranted(await CallSignal.requestPermissions())}
      >
        <Text style={s.btnText}>
          {granted ? 'Приемот е вклучен ✓' : 'Вклучи прием (дозволи)'}
        </Text>
      </Pressable>
      {granted === false && (
        <Text style={s.warn}>
          Без дозволите „Телефон“ и „Евиденција на повици“ апликацијата не може да ги слушне
          ѕвонењата.
        </Text>
      )}

      {pending.length > 0 && (
        <View style={s.card}>
          <Text style={s.cardTitle}>Пристигнува порака…</Text>
          <Text style={s.mono}>
            {pending
              .map((r) => (r.valid ? `${(r.durationMs / 1000).toFixed(1)}s` : 'одговорен'))
              .join('  ')}
          </Text>
        </View>
      )}

      <View style={s.row}>
        <Text style={s.h2}>Примени пораки</Text>
        {history.length > 0 && (
          <Pressable
            onPress={() => {
              CallSignal.clearHistory();
              refresh();
            }}
          >
            <Text style={s.link}>Избриши</Text>
          </Pressable>
        )}
      </View>
      {history.length === 0 ? (
        <Text style={s.hint}>
          Сè уште нема пораки. Не одговарај кога ѕвони партнерот: апликацијата ја мери должината
          на ѕвонењето.
        </Text>
      ) : (
        history.map((h, i) => (
          <View key={i} style={s.msg}>
            <Text style={s.msgText}>{h.text}</Text>
            <Text style={s.quickPattern}>
              {h.groups.join(' ')} · {h.rings} ѕвонења
            </Text>
          </View>
        ))
      )}
    </View>
  );
}

// ---- settings --------------------------------------------------------------------

function SettingsTab({
  number,
  codebook,
  onSave,
}: {
  number: string;
  codebook: Codebook;
  onSave: (n: string, cb: Codebook) => Promise<void>;
}) {
  const [n, setN] = useState(number);
  const [cbText, setCbText] = useState(codebookToText(codebook));

  useEffect(() => setN(number), [number]);
  useEffect(() => setCbText(codebookToText(codebook)), [codebook]);

  return (
    <View>
      <Text style={s.h2}>Број на партнерот</Text>
      <TextInput
        style={s.input}
        value={n}
        onChangeText={setN}
        placeholder="+38970123456"
        placeholderTextColor="#7a8699"
        keyboardType="phone-pad"
      />
      <Text style={s.hint}>
        На кој број се праќа и од кој број се примаат сигнали. Двата телефони треба да ја имаат
        апликацијата.
      </Text>

      <Text style={s.h2}>Кодна табела</Text>
      <TextInput
        style={[s.input, s.area]}
        value={cbText}
        onChangeText={setCbText}
        multiline
        autoCapitalize="none"
      />
      <Text style={s.hint}>
        Секој ред: шема = порака. „.“ кратко, „-“ долго, „|“ нова група. Табелата мора да биде
        иста на двата телефони. Непознатите шеми се читаат како Morse букви.
      </Text>

      <Pressable
        style={s.btn}
        onPress={async () => {
          const cb = textToCodebook(cbText);
          await onSave(n.trim(), cb);
          Alert.alert('Зачувано', `${Object.keys(cb).length} пораки во табелата.`);
        }}
      >
        <Text style={s.btnText}>Зачувај</Text>
      </Pressable>
      <Pressable style={[s.btn, s.btnGhost]} onPress={() => setCbText(codebookToText(DEFAULT_CODEBOOK))}>
        <Text style={s.btnText}>Врати стандардна табела</Text>
      </Pressable>
    </View>
  );
}

// ---- styles ----------------------------------------------------------------------

const s = StyleSheet.create({
  root: { flex: 1, backgroundColor: '#0f1722' },
  header: { paddingTop: 56, paddingHorizontal: 20, paddingBottom: 12 },
  title: { color: '#fff', fontSize: 26, fontWeight: '700' },
  subtitle: { color: '#9fb0c6', marginTop: 2 },
  tabs: { flexDirection: 'row', marginHorizontal: 16, backgroundColor: '#1b2533', borderRadius: 12, padding: 4 },
  tab: { flex: 1, paddingVertical: 10, borderRadius: 9, alignItems: 'center' },
  tabOn: { backgroundColor: '#2f6fed' },
  tabText: { color: '#9fb0c6', fontWeight: '600' },
  tabTextOn: { color: '#fff' },
  body: { padding: 16, paddingBottom: 48 },
  h2: { color: '#fff', fontSize: 17, fontWeight: '700', marginTop: 18, marginBottom: 8 },
  row: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  link: { color: '#ff7a7a', marginTop: 18 },
  quick: { backgroundColor: '#1b2533', borderRadius: 12, padding: 14, marginBottom: 8 },
  quickText: { color: '#fff', fontSize: 17, fontWeight: '600' },
  quickPattern: { color: '#7fa7ff', marginTop: 4, fontFamily: 'monospace' },
  input: {
    backgroundColor: '#1b2533',
    color: '#fff',
    borderRadius: 10,
    paddingHorizontal: 14,
    paddingVertical: 12,
    fontSize: 16,
  },
  area: { minHeight: 140, textAlignVertical: 'top', fontFamily: 'monospace' },
  hint: { color: '#9fb0c6', marginTop: 8, lineHeight: 20 },
  note: { color: '#7a8699', marginTop: 16, fontSize: 13, lineHeight: 18 },
  warn: { color: '#ffb84d', marginTop: 8 },
  btn: { backgroundColor: '#2f6fed', borderRadius: 12, padding: 14, alignItems: 'center', marginTop: 12 },
  btnOk: { backgroundColor: '#1f9d57' },
  btnDanger: { backgroundColor: '#d64545' },
  btnGhost: { backgroundColor: '#2a3646' },
  btnOff: { opacity: 0.4 },
  btnText: { color: '#fff', fontWeight: '700', fontSize: 16 },
  card: { backgroundColor: '#18324f', borderRadius: 12, padding: 14, marginBottom: 8 },
  cardTitle: { color: '#fff', fontWeight: '700', marginBottom: 6 },
  mono: { color: '#cfe0ff', fontFamily: 'monospace' },
  msg: { backgroundColor: '#1b2533', borderRadius: 12, padding: 14, marginBottom: 8 },
  msgText: { color: '#fff', fontSize: 18, fontWeight: '600' },
});
