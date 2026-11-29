# Compose UI reference

## Theme tokens

Current theme: `androidApp/src/main/kotlin/app/yeahbuddy/android/ui/Theme.kt`
(`YeahBuddyTheme(darkTheme = true)`, lime accent). Grow it like this — keep token
names identical to the iOS `Tokens` enum so both apps stay in step.

```kotlin
// ui/theme/Tokens.kt
@Immutable
// Names match docs/design/tokens.json › space (a code name can't start with a digit: 2xl → xl2).
data class Spacing(
    val xxs: Dp = 2.dp, val xs: Dp = 4.dp, val sm: Dp = 8.dp, val md: Dp = 12.dp, val lg: Dp = 16.dp,
    val xl: Dp = 20.dp,           // screen side margin
    val xl2: Dp = 24.dp, val xl3: Dp = 32.dp, val xl4: Dp = 40.dp, val xl5: Dp = 48.dp, val xl6: Dp = 64.dp,
)

object Sizes {                    // tokens.json › size
    val touchMin = 48.dp          // gym-first: never smaller
    val buttonPrimary = 56.dp     // log set, start workout, finish
}

val LocalSpacing = staticCompositionLocalOf { Spacing() }

@Composable
fun YeahBuddyTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) { // follows the system unless Profile → Appearance overrides
    val colors = if (darkTheme) DarkColors else LightColors
    CompositionLocalProvider(LocalSpacing provides Spacing()) {
        MaterialTheme(colorScheme = colors, typography = YeahBuddyTypography, content = content)
    }
}

// Usage
val spacing = LocalSpacing.current
Column(Modifier.padding(spacing.m)) { ... }
```

Colour roles:

| Role | Use |
|---|---|
| `primary` / `onPrimary` | The accent. Start workout, complete set, finish. Nothing else. |
| `background` / `onBackground` | Screen background |
| `surface`, `surfaceContainer*` / `onSurface` | Cards, sheets, rows |
| `onSurfaceVariant` | Secondary text (still ≥ 4.5:1 contrast) |
| `error` / `onError` | Errors, destructive actions |
| `outlineVariant` | Dividers |

Dark theme is default (gym lighting + OLED). Light theme must still work — every
screen gets a light preview.

## Set row (stateless, accessible, 48dp)

```kotlin
@Composable
fun SetRow(
    set: SetUi,
    onCompleted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val completedLabel = stringResource(R.string.set_completed)
    val notCompletedLabel = stringResource(R.string.set_not_completed)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.touchMin)
            .clip(MaterialTheme.shapes.medium)
            .toggleable(value = set.completed, role = Role.Checkbox, onValueChange = { onCompleted() })
            .semantics(mergeDescendants = true) {
                stateDescription = if (set.completed) completedLabel else notCompletedLabel
            }
            .padding(horizontal = LocalSpacing.current.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(set.indexLabel, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.width(LocalSpacing.current.m))
        Text(set.summary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(
            imageVector = if (set.completed) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
            contentDescription = null,            // row already announces the state
            tint = if (set.completed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
```

## Weight stepper

```kotlin
@Composable
fun WeightStepper(
    valueLabel: String,          // "62.5 kg" — formatted in shared code
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = onDecrease, modifier = Modifier.size(Sizes.primaryAction)) {
            Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.decrease_weight))
        }
        Text(
            text = valueLabel,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier
                .padding(horizontal = LocalSpacing.current.m)
                .semantics { liveRegion = LiveRegionMode.Polite },   // announce changes
        )
        FilledTonalIconButton(onClick = onIncrease, modifier = Modifier.size(Sizes.primaryAction)) {
            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.increase_weight))
        }
    }
}
```

## Screen with loading / error / content

```kotlin
@Composable
fun TodayScreen(state: TodayState, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(modifier = modifier, topBar = { TopAppBar(title = { Text(stringResource(R.string.tab_today)) }) }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val server = state.server) {
                ServerStatus.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is ServerStatus.Offline -> ErrorPanel(message = stringResource(R.string.offline), onRetry = onRetry)
                is ServerStatus.Online -> TodayContent(server, state.progressionExamples)
            }
        }
    }
}
```

## Preview data

```kotlin
internal object PreviewData {
    val sessionInProgress = WorkoutSessionState(
        title = "Push day",
        sets = listOf(
            SetUi(id = "1", indexLabel = "1", summary = "60 kg × 8", completed = true),
            SetUi(id = "2", indexLabel = "2", summary = "60 kg × 8", completed = false),
        ),
    )
}
```

Use `@PreviewLightDark`, `@PreviewFontScale`, and `@PreviewScreenSizes` for layouts that
must work on small phones.

## Stability config

```
// androidApp/compose_compiler_config.conf
app.yeahbuddy.*.*State
app.yeahbuddy.*.*Ui
app.yeahbuddy.model.*
kotlinx.datetime.*
```

```kotlin
// androidApp/build.gradle.kts
composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose_compiler_config.conf"))
}
```

Only list classes that really are immutable (all `val`, immutable collections by convention).

## Compose UI test (hoisted screen)

```kotlin
class WorkoutSessionScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun given_uncompletedSet_when_rowTapped_then_onSetCompletedCalledWithId() {
        var completedId: String? = null
        compose.setContent {
            YeahBuddyTheme {
                WorkoutSessionScreen(PreviewData.sessionInProgress, onSetCompleted = { completedId = it }, onWeightChanged = { _, _ -> }, onFinishClicked = {})
            }
        }
        compose.onAllNodes(hasStateDescription("Not completed"))[0].performClick()
        assertEquals("2", completedId)
    }
}
```

Assert what a user would notice (text, state, callback argument), never "it didn't crash".
