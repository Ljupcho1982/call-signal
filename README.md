# call-signal: детекција на ѕвонење и пауза (Android, Expo local module)

Приемникот никогаш не одговара. Модулот ги мери:

| Што се мери | Значење (стандардни прагови) |
|---|---|
| ѕвонење < 1 с | шум, се игнорира |
| ѕвонење 1–8 с | `.` (точка) |
| ѕвонење ≥ 8 с | `-` (цртичка) |
| пауза < 20 с | следен симбол во иста група |
| пауза 20–45 с | нова група (буква / код) |
| пауза > 45 с | пораката е завршена → декодирање + известување |
| одговорен / одбиен повик | се игнорира |

Препорачано кај испраќачот: кратко ~4 с, долго ~12 с, повторно бирање веднаш (симбол),
чекање ~30 с (нова група), потоа тишина.

## Инсталација

1. Копирај ја папката во `modules/call-signal` во Expo проектот.
2. `npx expo prebuild` и `npx expo run:android` (не работи во Expo Go).

## Употреба

```ts
import * as CallSignal from './modules/call-signal';

await CallSignal.requestPermissions();
CallSignal.configure('+38970123456', {
  '..-': 'Стигнав',
  '----': 'ИТНО, јави се',
  '..|-': 'Дојди по мене',   // повеќе групи, споени со |
});
const sub = CallSignal.addSignalListener(s => console.log(s.text, s.groups));
```

Непознатите групи се декодираат како Morse букви.

## Структура

- `SignalDecoder.kt`: чиста логика без Android, тестирана (`test/DecoderTest.kt`)
- `RingTracker.kt`: состојби RINGING/OFFHOOK/IDLE → `RingEvent`, чувано во SharedPreferences
- `CallStateReceiver.kt`: receiver во manifest (работи и кога апликацијата е затворена) + WorkManager за крај на порака
- `CallSignalModule.kt` / `index.ts`: мост кон React Native

## Тест

```
kotlinc android/src/main/java/expo/modules/callsignal/SignalDecoder.kt test/DecoderTest.kt -include-runtime -d t.jar
java -cp t.jar DecoderTestKt
```

## Ограничувања

- `READ_CALL_LOG` е потребен за бројот на повикувачот. Google Play го дозволува само за default dialer апликации, па дистрибуирај како APK.
- Прагот ги апсорбира доцнењата на мрежата (1–3 с), но калибрирај со вистински повици преку `pendingRings()`.
- WorkManager не е прецизен до секунда; известувањето може да доцни неколку секунди по крајот на пораката.
