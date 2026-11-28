package com.aura.caradeverga

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collectLatest

class MainActivity : ComponentActivity() {
    private lateinit var model: AppViewModel
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        model = ViewModelProvider(this)[AppViewModel::class.java]
        val appearancePrefs = getSharedPreferences("rabbit_mizar_appearance", MODE_PRIVATE)
        setContent {
            var appearance by remember { mutableStateOf(AppearanceMode.fromStored(appearancePrefs.getString("mode", null))) }
            CaraTheme(appearance) {
                CaraApp(model, appearanceMode = appearance, onAppearanceChange = { selected ->
                    appearancePrefs.edit().putString("mode", selected.name).apply()
                    appearance = selected
                })
            }
        }
    }
    override fun onResume() { super.onResume(); if (::model.isInitialized) model.refreshDate() }
}

enum class AppearanceMode(val label: String) {
    SYSTEM("Sistema"), LIGHT("Claro"), DARK("Oscuro");
    companion object {
        fun fromStored(value: String?): AppearanceMode = entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

@Composable
fun CaraTheme(appearance: AppearanceMode = AppearanceMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (appearance) {
        AppearanceMode.SYSTEM -> isSystemInDarkTheme()
        AppearanceMode.LIGHT -> false
        AppearanceMode.DARK -> true
    }
    val colors = if (dark) darkColorScheme(
        primary = Color(0xFFF0B7D8), onPrimary = Color(0xFF42223B), primaryContainer = Color(0xFF633C59),
        onPrimaryContainer = Color(0xFFFFD8EE), secondary = Color(0xFFE1BED1),
        background = Color(0xFF151219), surface = Color(0xFF151219), surfaceContainer = Color(0xFF28222D),
        surfaceVariant = Color(0xFF493E4A), onSurfaceVariant = Color(0xFFD2C5D0)
    ) else lightColorScheme(
        primary = Color(0xFF81466A), onPrimary = Color.White, primaryContainer = Color(0xFFF7DCEB),
        onPrimaryContainer = Color(0xFF421B35), secondary = Color(0xFF765268),
        background = Color(0xFFFCF9FC), surface = Color(0xFFFCF9FC), surfaceContainer = Color(0xFFF3EEF3),
        surfaceVariant = Color(0xFFEAE0E9), onSurfaceVariant = Color(0xFF594B56)
    )
    MaterialTheme(colorScheme = colors, content = content)
}

data class Confirmation(val title: String, val text: String, val action: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaraApp(vm: AppViewModel, appearanceMode: AppearanceMode = AppearanceMode.SYSTEM,
    onAppearanceChange: (AppearanceMode) -> Unit = {}) {
    val s by vm.ledger.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val fatal by vm.fatal.collectAsStateWithLifecycle()
    val pendingImport by vm.pendingImport.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var route by rememberSaveable { mutableStateOf("main") }
    var customerId by rememberSaveable { mutableLongStateOf(0L) }
    var loanId by rememberSaveable { mutableLongStateOf(0L) }
    var installmentId by rememberSaveable { mutableLongStateOf(0L) }
    var correctionId by rememberSaveable { mutableLongStateOf(0L) }
    var loanDialog by rememberSaveable { mutableStateOf("") }
    var editCustomer by rememberSaveable { mutableStateOf<Long?>(null) }
    var continueAfterCustomer by rememberSaveable { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<Confirmation?>(null) }
    val snack = remember { SnackbarHostState() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { if (it != null) vm.export(it) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vm.readImport(it) }
    LaunchedEffect(Unit) { vm.events.collectLatest { snack.showSnackbar(it) } }
    // A receipt from the previous screen must not cover the next form's actions.
    LaunchedEffect(route, tab) { snack.currentSnackbarData?.dismiss() }
    val goCustomer: (Long) -> Unit = { customerId = it; route = "customer" }
    val goLoan: (Loan) -> Unit = { customerId = it.customerId; loanId = it.id; loanDialog = ""; route = "loan" }
    val newLoan: (Long) -> Unit = { customerId = it; route = if (it == 0L) "select" else "newLoan" }
    val goBack: () -> Unit = {
        if (loanDialog.isNotEmpty()) loanDialog = ""
        else route = when (route) { "loan" -> "customer"; "newLoan" -> "customer"; else -> "main" }
    }
    BackHandler(enabled = route != "main" && editCustomer == null && installmentId == 0L) { goBack() }
    val title = when (route) {
        "customer" -> "Cliente"
        "loan" -> "Préstamo #$loanId"
        "select" -> "Elegir cliente"
        "newLoan" -> "Nuevo préstamo"
        else -> listOf("Rabbit: Mizar", "Clientes", "Resumen", "Ajustes")[tab]
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text(title) }, navigationIcon = {
            if (route != "main") IconButton(onClick = goBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
        }) },
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            if (route == "main") NavigationBar {
                val icons = listOf(Icons.Default.Home, Icons.Default.Person, Icons.Default.DateRange, Icons.Default.Settings)
                listOf("Inicio", "Clientes", "Resumen", "Ajustes").forEachIndexed { n, label ->
                    NavigationBarItem(selected = tab == n, onClick = { tab = n }, icon = { Icon(icons[n], null) }, label = { Text(label) })
                }
            }
        },
        floatingActionButton = {
            if (loaded && !busy && ((route == "main" && tab in 0..1) || (route == "customer" && s.customerById[customerId]?.archived == false))) {
                ExtendedFloatingActionButton(onClick = { newLoan(if (route == "customer") customerId else 0L) }, icon = { Icon(Icons.Default.Add, null) }, text = { Text("Nuevo préstamo") })
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            when {
                fatal != null -> EmptyState("No se pudo abrir la app", fatal!!)
                !loaded -> Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) { CircularProgressIndicator() }
                route == "select" -> CustomerPicker(s, onSelect = { newLoan(it.id) }, onCreate = { continueAfterCustomer = true; editCustomer = 0L })
                route == "newLoan" -> s.customerById[customerId]?.let { c -> NewLoanScreen(c, s.plans, today, busy) { input ->
                    vm.action("Préstamo guardado.", after = { route = "loan" }) {
                        loanId = vm.repository.newLoan(c.id, input, today)
                    }
                } } ?: EmptyState("Cliente no disponible", "Volvé y seleccioná un cliente.")
                route == "customer" -> s.customerById[customerId]?.let { c -> CustomerScreen(s, c, today, busy,
                    onLoan = goLoan, onEdit = { continueAfterCustomer = false; editCustomer = c.id },
                    onArchive = { confirmation = Confirmation(if (c.archived) "¿Restaurar cliente?" else "¿Archivar cliente?", if (c.archived) "Volverá a la lista de clientes." else "Se conserva todo el historial. Las deudas seguirán apareciendo en Inicio y Resumen.") {
                        vm.action(if (c.archived) "Cliente restaurado." else "Cliente archivado.") { vm.repository.archiveCustomer(c.id, !c.archived) }
                    } }, onDelete = { confirmation = Confirmation("¿Eliminar cliente?", "Se eliminará a ${c.displayName}. Esta acción no se puede deshacer.") {
                        vm.action("Cliente eliminado.", after = { route = "main" }) { vm.repository.deleteCustomer(c.id) }
                    } }) } ?: EmptyState("Cliente no disponible", "El cliente se eliminó o la copia de seguridad lo reemplazó.")
                route == "loan" -> s.loanById[loanId]?.let { l -> LoanScreen(s, l, today, busy, onInstallment = { installmentId = it.id }, onDelete = {
                    val ids = s.installmentsByLoan[l.id].orEmpty().map { it.id }.toSet()
                    val count = s.payments.count { it.installmentId in ids }
                    confirmation = Confirmation("¿Eliminar préstamo #${l.id}?", "Se borrarán este préstamo, sus ${l.installmentCount} cuotas y $count movimientos de pago. Sus importes dejarán de aparecer en caja. No se puede deshacer.") {
                        vm.action("Préstamo eliminado.", after = { route = "customer" }) { vm.repository.deleteLoan(l.id) }
                    }
                }, onPayment = { loanDialog = "payment" }, onExtend = { loanDialog = "extension" },
                    onEdit = { loanDialog = "edit" }, onReschedule = { loanDialog = "reschedule" },
                    onEditMovement = { correctionId = it.id; loanDialog = "correct" },
                    onDeleteMovement = { movement -> confirmation = Confirmation(
                        if (movement.type == MovementType.CAPITAL_EXTENSION) "¿Revertir esta ampliación?" else "¿Corregir este abono?",
                        if (movement.type == MovementType.CAPITAL_EXTENSION) "Se revertirá el desembolso de ${Money.format(movement.amount)} del ${displayDate(movement.date)} y sus intereses pactados. La corrección quedará en el historial."
                        else "Se eliminará el abono de ${Money.format(movement.amount)} del ${displayDate(movement.date)} y se restaurará el saldo anterior. La corrección quedará en el historial.") {
                        vm.action(if (movement.type == MovementType.CAPITAL_EXTENSION) "Ampliación revertida." else "Abono corregido.") { vm.repository.deleteMovement(movement.id) }
                    } }) } ?: EmptyState("Préstamo no disponible", "Volvé al historial del cliente.")
                else -> when (tab) {
                    0 -> HomeScreen(s, today) { installmentId = it.id }
                    1 -> CustomersScreen(s, today, onCustomer = { goCustomer(it.id) }, onCreate = { continueAfterCustomer = false; editCustomer = 0L })
                    2 -> SummaryScreen(s, today, busy) { month, rate ->
                        vm.action("Inflación guardada para ${month}.") { vm.repository.updateInflationRate(month, rate) }
                    }
                    3 -> SettingsScreen(s, busy,
                        onPlans = { plans -> vm.action("Planes guardados. Los préstamos anteriores conservan su tasa.") { vm.repository.updatePlans(plans) } },
                        onExport = { export.launch("CaraDeVerga-${today}.json") },
                        onImport = { import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                        onDemo = { confirmation = Confirmation("¿Cargar ejemplos?", "Se crearán clientes ficticios y cuotas de prueba. Para trabajar con datos reales, podés borrar los préstamos de ejemplo y luego sus clientes.") {
                            vm.action("Ejemplos cargados.", after = { tab = 0 }) { vm.repository.loadDemo(today) }
                        } },
                        appearanceMode = appearanceMode,
                        onAppearanceChange = onAppearanceChange)
                }
            }
        }
    }
    editCustomer?.let { id -> CustomerForm(if (id == 0L) null else s.customerById[id], busy,
        onDismiss = { if (!busy) editCustomer = null }, onSave = { customer ->
            vm.action("Cliente guardado.", after = { editCustomer = null; route = if (continueAfterCustomer) "newLoan" else "customer" }) {
                customerId = vm.repository.saveCustomer(customer)
            }
        }) }
    s.installmentById[installmentId]?.let { i -> PaymentDialog(s, i, today, busy,
        onDismiss = { if (!busy) installmentId = 0L }, onPayment = { amount, date ->
            vm.action("Pago registrado.", after = { installmentId = 0L }) { vm.repository.registerPayment(i.id, amount, date, today) }
        }, onDelete = { p -> confirmation = Confirmation("¿Eliminar pago?", "Se eliminará el cobro de ${Money.format(p.amount)} del ${displayDate(p.paymentDate)}. La cuota volverá a mostrar ese saldo pendiente.") {
            vm.action("Pago eliminado.") { vm.repository.deletePayment(p.id) }
        } }) }
    s.loanById[loanId]?.let { l -> when (loanDialog) {
        "payment" -> LoanPaymentDialog(s, l, today, busy, onDismiss = { if (!busy) loanDialog = "" }, onSave = { amount, date, percent, notes ->
            vm.action("Abono registrado.", after = { loanDialog = "" }) { vm.repository.registerLoanPayment(l.id, amount, date, percent, notes, today) }
        })
        "extension" -> ExtensionDialog(l, today, l.interestRateBps, busy, onDismiss = { if (!busy) loanDialog = "" }, onSave = { amount, date, rate, due, notes ->
            vm.action("Préstamo ampliado.", after = { loanDialog = "" }) { vm.repository.extendLoan(l.id, amount, date, rate, due, notes, today) }
        })
        "correct" -> s.history(l).find { it.id == correctionId }?.let { movement ->
            CorrectMovementDialog(movement, busy, { loanDialog = "" }) { amount, date, rate, notes ->
                vm.action("Movimiento corregido.", after = { loanDialog = "" }) {
                    vm.repository.correctMovement(l.id, movement.id, amount, date, rate, notes, today)
                }
            }
        }
        "reschedule" -> ScheduleDialog(s, l, busy, { loanDialog = "" }) { changes ->
            vm.action("Vencimientos actualizados.", after = { loanDialog = "" }) { vm.repository.reschedule(l.id, changes, today) }
        }
        "edit" -> EditLoanDialog(s, l, busy, onDismiss = { if (!busy) loanDialog = "" }, onSave = { name, principal, rate, count, loanDate, firstDue, frequency, notes ->
            val applyEdit = {
                vm.action("Préstamo actualizado.", after = { loanDialog = "" }) {
                    vm.repository.editLoan(l.id, name, principal, rate, count, loanDate, firstDue, frequency, notes, today)
                }
            }
            if (s.balance(l) < l.totalAmount && (rate != l.interestRateBps || principal != l.principal)) {
                confirmation = Confirmation("¿Corregir las condiciones originales?",
                    "Se recalculará cuánto de los cobros anteriores corresponde a capital e interés. Los importes cobrados se conservan.", applyEdit)
            } else applyEdit()
        })
        else -> Unit
    } }
    confirmation?.let { c -> AlertDialog(onDismissRequest = { confirmation = null }, modifier = Modifier.fillMaxWidth(0.92f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(c.title) }, text = { Text(c.text) },
        confirmButton = { TextButton(enabled = !busy, onClick = { confirmation = null; c.action() }) { Text("Confirmar") } },
        dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Cancelar") } }) }
    pendingImport?.let { imported -> AlertDialog(onDismissRequest = { if (!busy) vm.pendingImport.value = null }, modifier = Modifier.fillMaxWidth(0.92f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("¿Restaurar esta copia?") }, text = {
            Text("${imported.customers.size} clientes · ${imported.loans.size} préstamos · ${imported.payments.size} pagos · ${imported.movements.size} movimientos · ${imported.inflationRates.size} tasas mensuales\n\nReemplazará TODOS los datos y planes actuales. Exportá primero una copia si querés conservarlos.")
        }, confirmButton = { TextButton(enabled = !busy, onClick = {
            vm.action("Copia restaurada.", after = { vm.pendingImport.value = null; route = "main"; tab = 0; installmentId = 0L }) { vm.repository.restore(imported, today) }
        }) { Text("Reemplazar y restaurar") } }, dismissButton = { TextButton(enabled = !busy, onClick = { vm.pendingImport.value = null }) { Text("Cancelar") } }) }
}
