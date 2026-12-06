package top.e404.training

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.nullable
import top.e404.training.shared.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import java.time.ZoneId

class MainActivity : ComponentActivity() {
    private lateinit var model: TrainingViewModel
    private lateinit var updates: AppUpdateViewModel
    private var permissionRevision by mutableIntStateOf(0)
    private var pendingWorkoutIntent by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        model = ViewModelProvider(this)[TrainingViewModel::class.java]
        updates = ViewModelProvider(this)[AppUpdateViewModel::class.java]
        val launchIntent = intent
        pendingWorkoutIntent = launchIntent?.getStringExtra("training.destination") == "workout"
        launchIntent?.removeExtra("training.destination")
        setContent {
            val preferences = (application as TrainingApplication).preferences
            val choices by preferences.data.collectAsStateWithLifecycle()
            TrainingTheme(choices.appearance) {
                TrainingApp(model, permissionRevision, preferences, updates, pendingWorkoutIntent) { pendingWorkoutIntent = false }
                AppUpdatePrompt(updates)
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        val openWorkout = intent.getStringExtra("training.destination") == "workout"
        intent.removeExtra("training.destination")
        setIntent(intent)
        if (openWorkout) pendingWorkoutIntent = true
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // 快速从桌面返回可能只经过 onPause，不会触发 onStop。
        updates.onBackground()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) updates.onBackground()
    }

    override fun onResume() {
        super.onResume()
        updates.onForeground(applicationContext)
        permissionRevision++
        model.action { model.repository.restoreTimer(); model.repository.enqueueSync() }
    }
}

private object Routes {
    const val workout = "workout"
    const val diet = "diet"
    const val history = "history"
    const val settings = "settings"
    const val split = "split"
    const val equipment = "equipment"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrainingApp(viewModel: TrainingViewModel, permissionRevision: Int, preferences: AppPreferences, updates: AppUpdateViewModel, openWorkout: Boolean = false, consumedWorkout: () -> Unit = {}) {
    val state by viewModel.repository.data.collectAsStateWithLifecycle()
    val choices by preferences.data.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val nav = androidx.navigation.compose.rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: Routes.workout
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable(stateSaver = jsonSaver(Document.serializer().nullable)) { mutableStateOf<Document?>(null) }
    var selectedDay by rememberSaveable { mutableStateOf<String?>(null) }
    val today = rememberUtc8Today()
    var showGuide by rememberSaveable { mutableStateOf(false) }
    var preparedDate by remember { mutableStateOf<LocalDate?>(null) }
    val preparedTraining by viewModel.repository.preparedTraining.collectAsStateWithLifecycle()
    val todaySession = remember(state.documents[Kind.session], today) {
        state.records(Kind.session).map { it.value<Session>() }
            .filter { sessionDate(it) == today }
            .singleOrNull()
    }
    val effectiveTodaySession = todaySession?.takeIf { it.status == "active" || it.results.isNotEmpty() }
    val currentTraining = effectiveTodaySession ?: preparedTraining?.takeIf { sessionDate(it) == today }
    val workoutTraining = currentTraining?.takeIf { it.status == "active" || effectiveTodaySession == null }
    val completedToday = currentTraining?.takeIf { it.results.isNotEmpty() && it.status != "active" }
    val syncSnackbarHostState = remember { SnackbarHostState() }
    var showingSyncConflicts by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(
        state.ready, today, state.documents[Kind.arrangement], state.pendingArrangementMigration, state.documents[Kind.program],
        state.documents[Kind.plan], state.documents[Kind.exercise], state.documents[Kind.muscle],
        state.documents[Kind.equipment], state.documents[Kind.gym], state.documents[Kind.session]
    ) {
        preparedDate = null
        if (state.ready) {
            viewModel.prepareToday(today) { preparedDate = today }
        }
    }
    LaunchedEffect(state.ready) {
        if (state.ready && choices.guide == null) {
            if (viewModel.repository.vault.load().configured || listOf(Kind.program, Kind.plan, Kind.session).any { state.records(it).isNotEmpty() })
                preferences.finishGuide("existing")
            else showGuide = true
        }
    }
    LaunchedEffect(openWorkout, currentTraining?.id) {
        if (openWorkout) {
            selectedDay = null
            nav.navigate(Routes.workout) { launchSingleTop = true }
            consumedWorkout()
        }
    }
    val mainRoute = route in setOf(Routes.workout, Routes.diet, Routes.history)
    val navigateMain: (String) -> Unit = { destination ->
        selectedDay = null
        nav.navigate(destination) {
            popUpTo(nav.graph.startDestinationId) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        ModalDrawerSheet {
            Text("个人训练", Modifier.padding(24.dp), style = MaterialTheme.typography.headlineSmall)
            NavigationDrawerItem(label = { Text("设置") }, selected = false, onClick = { nav.navigate(Routes.settings); scope.launch { drawer.close() } }, modifier = Modifier.padding(horizontal = 12.dp))
            NavigationDrawerItem(label = { Text("分化设置") }, selected = route == Routes.split, onClick = { nav.navigate(Routes.split); scope.launch { drawer.close() } }, modifier = Modifier.padding(horizontal = 12.dp))
            NavigationDrawerItem(label = { Text("记录其他运动") }, selected = false, onClick = {
                val id = newId()
                editing = document(Kind.activity, id, ActivityRecord(id, "", today.toString()))
                scope.launch { drawer.close() }
            }, modifier = Modifier.padding(horizontal = 12.dp))
            NavigationDrawerItem(label = { Text("器械设置") }, selected = route == Routes.equipment, onClick = { nav.navigate(Routes.equipment); scope.launch { drawer.close() } }, modifier = Modifier.padding(horizontal = 12.dp))
            NavigationDrawerItem(label = { Text("使用教程") }, selected = false, onClick = { showGuide = true; scope.launch { drawer.close() } }, modifier = Modifier.padding(horizontal = 12.dp))
        }
    }) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(when (route) { Routes.equipment -> "器械设置"; Routes.settings -> "设置"; Routes.split -> "分化设置"; Routes.workout -> "训练"; Routes.diet -> "饮食热量"; else -> "运动记录" }) },
                    navigationIcon = {
                        if (!mainRoute) TextButton(onClick = { nav.popBackStack() }) { Text("返回") }
                        else IconButton(onClick = { scope.launch { drawer.open() } }, modifier = Modifier.semantics { contentDescription = "打开菜单" }) { NavigationGlyph("菜单") }
                    },
                    actions = {
                        if (route == Routes.workout && effectiveTodaySession == null) {
                            val program = state.arrangement?.programId?.let { state.record(Kind.program, it)?.value<Program>() }
                            if (program != null) {
                                val current = currentTraining?.snapshot?.slotId ?: program.slots.first().id
                                Choice("今日分化", current, program.slots.map { it.id to it.name }, { viewModel.selectNextOverride(program.id, it) }, Modifier.widthIn(max = 140.dp))
                            }
                        }
                        if (route == Routes.history) {
                            HistorySyncControls(state, viewModel, syncSnackbarHostState) { showingSyncConflicts = true }
                        }
                    }
                )
            },
        ) { padding ->
            Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()) {
                NavHost(navController = nav, startDestination = Routes.workout, modifier = Modifier.fillMaxSize()) {
                    composable(Routes.equipment) {
                        EquipmentList(choices.missingEquipment, preferences::setEquipmentMissing)
                    }
                    composable(Routes.workout) {
                        MainRouteContainer(Routes.workout, navigateMain) {
                            when {
                                workoutTraining != null -> key(workoutTraining.id) { WorkoutScreen(workoutTraining, state, viewModel, permissionRevision) }
                                completedToday != null -> key(completedToday.id) { CompletedTrainingScreen(completedToday, today, viewModel) }
                                preparedDate != today -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                                else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Button(onClick = { nav.navigate(Routes.split) }) { Text("配置分化动作") } }
                        }
                        }
                    }
                    composable(Routes.diet) {
                        MainRouteContainer(Routes.diet, navigateMain) { DietScreen(state, today, viewModel) }
                    }
                    composable(Routes.history) {
                        MainRouteContainer(Routes.history, navigateMain) {
                            Box(Modifier.fillMaxSize()) {
                                HistoryCalendarScreen(state = state, today = today, viewModel = viewModel, onDay = { date -> selectedDay = date })
                                SnackbarHost(syncSnackbarHostState, Modifier.align(Alignment.BottomCenter))
                            }
                        }
                    }
                    composable(Routes.settings) {
                        SettingsScreen(viewModel, permissionRevision, preferences, updates)
                    }
                    composable(Routes.split) {
                        val program = state.arrangement?.programId?.let { state.record(Kind.program, it)?.value<Program>() }
                        RoundEditorScreen(state, viewModel, program) { nav.popBackStack() }
                    }
                }
            }
        }
    }
    BackHandler(enabled = drawer.isOpen) {
        scope.launch { drawer.close() }
    }
    selectedDay?.let { date ->
        DayHistoryDialog(date, today, state, viewModel, onDismiss = { selectedDay = null })
    }
    if (showingSyncConflicts) ConflictResolutionDialog(state, viewModel) { showingSyncConflicts = false }
    editing?.let { source -> ActivityEditor(source, viewModel) { editing = null } }
    if (showGuide) FirstUseGuide(viewModel, permissionRevision, { if (choices.guide == null) preferences.finishGuide("skipped"); showGuide = false }) { choosePlan ->
        preferences.finishGuide("completed"); showGuide = false
        if (choosePlan) nav.navigate(Routes.split)
    }
    message?.let { text -> AlertDialog(onDismissRequest = viewModel::dismissMessage, title = { Text("操作未完成") }, text = { Text(text) }, confirmButton = { TextButton(onClick = viewModel::dismissMessage) { Text("知道了") } }) }
}


@Composable private fun NavigationGlyph(name: String) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val unit = size.width / 24f
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, Offset(x1 * unit, y1 * unit), Offset(x2 * unit, y2 * unit), strokeWidth = 2 * unit)
        when (name) {
            "菜单" -> { line(3f, 6f, 21f, 6f); line(3f, 12f, 21f, 12f); line(3f, 18f, 21f, 18f) }
            "开始训练" -> { line(7f, 4f, 20f, 12f); line(20f, 12f, 7f, 20f); line(7f, 20f, 7f, 4f) }
            "饮食热量" -> { line(6f, 4f, 6f, 20f); line(9f, 4f, 9f, 9f); line(3f, 4f, 3f, 9f); line(3f, 9f, 9f, 9f); line(18f, 4f, 18f, 20f); line(15f, 5f, 15f, 11f); line(15f, 11f, 18f, 11f) }
            "运动记录" -> { drawCircle(color, 10 * unit, style = Stroke(2 * unit)); line(12f, 6f, 12f, 12f); line(12f, 12f, 17f, 15f) }
        }
    }
}




@Composable
private fun rememberUtc8Today(): LocalDate {
    val zone = remember { ZoneId.of("Asia/Shanghai") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var today by remember { mutableStateOf(LocalDate.now(zone)) }
    LaunchedEffect(lifecycle, zone) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = java.time.ZonedDateTime.now(zone)
                today = now.toLocalDate()
                delay(java.time.Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(zone)).toMillis().coerceAtLeast(1))
            }
        }
    }
    return today
}

/** 主页面保留内容高度与导航位置。 */
@Composable
private fun MainRouteContainer(
    route: String,
    onNavigate: (String) -> Unit,
    content: @Composable () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        NavigationBar {
            listOf(Routes.workout to "开始训练", Routes.diet to "饮食热量", Routes.history to "运动记录").forEach { (destination, title) ->
                NavigationBarItem(selected = route == destination, onClick = { onNavigate(destination) },
                    modifier = Modifier.semantics { contentDescription = title }, icon = { NavigationGlyph(title) }, label = { Text(title) })
            }
        }
    }
}
