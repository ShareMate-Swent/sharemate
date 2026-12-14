// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.android.sharemate.model.auth.AuthSession
import com.android.sharemate.model.auth.FirebaseAuthRepository
import com.android.sharemate.model.auth.FirestorePseudoRepository
import com.android.sharemate.model.barcode.BarcodeScanner
import com.android.sharemate.model.barcode.MlKitBarcodeScanner
import com.android.sharemate.model.chat.AndroidPendingFridgeActivityStore
import com.android.sharemate.model.chat.ChatRepository
import com.android.sharemate.model.chat.FirebaseChatRepository
import com.android.sharemate.model.finance.FirebaseExpenseSubmissionRepository
import com.android.sharemate.model.finance.FirestoreDirectExpenseRepository
import com.android.sharemate.model.finance.FirestoreHouseholdFinanceRepository
import com.android.sharemate.model.finance.FirestoreSettlementRepository
import com.android.sharemate.model.finance.HouseholdFinanceRepository
import com.android.sharemate.model.finance.ManualDebtFeedback
import com.android.sharemate.model.finance.WorkManagerManualDebtQueue
import com.android.sharemate.model.household.AndroidDeletedHouseholdStore
import com.android.sharemate.model.household.DeletedHouseholdStore
import com.android.sharemate.model.household.FirebasePrivateHouseholdDeletionRepository
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.Household
import com.android.sharemate.model.household.HouseholdEntryGuard
import com.android.sharemate.model.household.HouseholdRepository
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.model.household.LeaveHouseholdAction
import com.android.sharemate.model.household.LeftHouseholdFilter
import com.android.sharemate.model.household.PrivateHouseholdDeletionRepository
import com.android.sharemate.model.image.AndroidPersonalPhotoFiles
import com.android.sharemate.model.image.FirebasePersonalPhotoRepository
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.image.FridgeImageCache
import com.android.sharemate.model.incident.ChatIncidentReportSender
import com.android.sharemate.model.incident.FirebaseIncidentPhotoRepository
import com.android.sharemate.model.item.FirebaseItemRepository
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.product.OpenFoodFactsProductCatalogRepository
import com.android.sharemate.model.product.ProductCatalogRepository
import com.android.sharemate.model.profile.FirebaseProfilePhotoRepository
import com.android.sharemate.model.profile.FirestoreUserProfileRepository
import com.android.sharemate.model.profile.ProfilePhotoRepository
import com.android.sharemate.model.profile.UserProfileRepository
import com.android.sharemate.model.receipt.FirebaseReceiptCloudRepository
import com.android.sharemate.model.receipt.ReceiptCloudRepository
import com.android.sharemate.model.receipt.ReceiptMembershipObserver
import com.android.sharemate.model.recipes.FirebaseRecipeDetailRepository
import com.android.sharemate.model.recipes.FirebaseRecipeRepository
import com.android.sharemate.model.recipes.FridgeRecipeCooking
import com.android.sharemate.model.recipes.NoRecipeCooking
import com.android.sharemate.model.recipes.RecipeCooking
import com.android.sharemate.model.recipes.RecipeDetailRepository
import com.android.sharemate.model.recipes.RecipeFavoritesRepository
import com.android.sharemate.model.recipes.RecipeIngredientExpiryProvider
import com.android.sharemate.model.recipes.RecipeIngredientProvider
import com.android.sharemate.model.recipes.RecipePreviewStore
import com.android.sharemate.model.recipes.RecipeRepository
import com.android.sharemate.model.recipes.SharedPreferencesRecipePreviews
import com.android.sharemate.model.sync.MonitoredItemRepository
import com.android.sharemate.model.sync.SyncStatusHost
import com.android.sharemate.model.sync.isOnline
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.ExpirationPreferencesRepository
import com.android.sharemate.model.user.FirebaseExpirationPreferencesRepository
import com.android.sharemate.model.user.FirebaseMemberNameRepository
import com.android.sharemate.model.user.FirebasePseudoRepository
import com.android.sharemate.model.user.MemberNameRepository
import com.android.sharemate.model.user.PseudoRepository
import com.android.sharemate.notifications.NotificationChannelRegistrar
import com.android.sharemate.notifications.NotificationPermission
import com.android.sharemate.notifications.NotificationScheduler
import com.android.sharemate.notifications.push.DeviceId
import com.android.sharemate.notifications.push.FirebaseCurrentUserIdProvider
import com.android.sharemate.notifications.push.PushTokenCleaningAuthRepository
import com.android.sharemate.notifications.push.PushTokenRefreshScheduler
import com.android.sharemate.notifications.push.PushTokenRegistrar
import com.android.sharemate.notifications.push.PushTokenRegistrarFactory
import com.android.sharemate.resources.C
import com.android.sharemate.ui.auth.AuthViewModel
import com.android.sharemate.ui.auth.CredentialManagerGoogleSignIn
import com.android.sharemate.ui.chat.ChatScreen
import com.android.sharemate.ui.chat.ChatSendFailures
import com.android.sharemate.ui.chat.ChatViewModel
import com.android.sharemate.ui.finance.BalancesRoute
import com.android.sharemate.ui.finance.ExpenseChangesViewModel
import com.android.sharemate.ui.finance.canViewBalances
import com.android.sharemate.ui.finance.message
import com.android.sharemate.ui.fridge.AddItemHost
import com.android.sharemate.ui.fridge.FridgeScreen
import com.android.sharemate.ui.fridge.FridgeViewModel
import com.android.sharemate.ui.household.AuthHouseholdGate
import com.android.sharemate.ui.household.DeletePrivateHouseholdViewModel
import com.android.sharemate.ui.household.HouseholdMembersScreen
import com.android.sharemate.ui.household.HouseholdMembersViewModel
import com.android.sharemate.ui.household.LeaveHouseholdViewModel
import com.android.sharemate.ui.incident.IncidentReportRoute
import com.android.sharemate.ui.navigation.AddItemMenuViewModel
import com.android.sharemate.ui.navigation.AddItemMethod
import com.android.sharemate.ui.navigation.AddItemSheet
import com.android.sharemate.ui.navigation.AppBottomBar
import com.android.sharemate.ui.navigation.AppDeepLinks
import com.android.sharemate.ui.navigation.AppRoutes
import com.android.sharemate.ui.navigation.AppSection
import com.android.sharemate.ui.navigation.ProfileEntry
import com.android.sharemate.ui.navigation.ScreenTransitions
import com.android.sharemate.ui.navigation.ScreenViewModelKeys
import com.android.sharemate.ui.navigation.TopLevelDestination
import com.android.sharemate.ui.navigation.cancelAddItem
import com.android.sharemate.ui.navigation.leave
import com.android.sharemate.ui.navigation.openDeepLink
import com.android.sharemate.ui.navigation.rememberFridgeEntry
import com.android.sharemate.ui.navigation.selectTab
import com.android.sharemate.ui.navigation.startAddItem
import com.android.sharemate.ui.navigation.tabGraph
import com.android.sharemate.ui.profile.ProfilePhotoPicker
import com.android.sharemate.ui.profile.profilePhotoCamera
import com.android.sharemate.ui.receipts.ReceiptsScreen
import com.android.sharemate.ui.recipes.RecipeDetailScreen
import com.android.sharemate.ui.recipes.RecipeDetailViewModel
import com.android.sharemate.ui.recipes.RecipesScreen
import com.android.sharemate.ui.recipes.RecipesViewModel
import com.android.sharemate.ui.recipes.keepingLastKnown
import com.android.sharemate.ui.recipes.recipeDetailRoute
import com.android.sharemate.ui.recipes.recipeDetailViewModelKey
import com.android.sharemate.ui.settings.EditProfileScreen
import com.android.sharemate.ui.settings.EditProfileViewModel
import com.android.sharemate.ui.settings.NotificationSettingsScreen
import com.android.sharemate.ui.settings.NotificationSettingsViewModel
import com.android.sharemate.ui.settings.SettingsScreen
import com.android.sharemate.ui.settings.SettingsViewModel
import com.android.sharemate.ui.settings.openSystemNotificationSettings
import com.android.sharemate.ui.settings.rememberSystemNotificationsAllowed
import com.android.sharemate.ui.startup.LaunchStage
import com.android.sharemate.ui.startup.LaunchStatus
import com.android.sharemate.ui.startup.LocalLaunchVisible
import com.android.sharemate.ui.startup.ReportLaunch
import com.android.sharemate.ui.sync.LocalSyncStatus
import com.android.sharemate.ui.sync.SyncAwareLaunch
import com.android.sharemate.ui.sync.SyncStatusBanner
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.messaging.FirebaseMessaging
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch

open class MainActivity : ComponentActivity() {
  private var pendingDeepLinkIntent by mutableStateOf<Intent?>(null)

  private val fridgeImageCache by lazy {
    val context = applicationContext
    processImageCache
        ?: FridgeImageCache(
                context = context,
                diskCache = FridgeImageCache.diskCache(File(context.cacheDir, "fridge-thumbnails")),
                storageBucket = profilePhotoBucket.orEmpty(),
                isCurrentUser = { FirebaseAuth.getInstance().currentUser?.uid == it })
            .also { processImageCache = it }
  }

  private val currentUser by lazy { FirebaseCurrentUserIdProvider(FirebaseAuth.getInstance()) }
  private val authRepository: PushTokenCleaningAuthRepository by lazy {
    PushTokenCleaningAuthRepository(
        delegate =
            FirebaseAuthRepository(
                FirebaseAuth.getInstance(),
                FirestorePseudoRepository(FirebaseFirestore.getInstance())),
        currentUser = currentUser,
        registrar = pushTokenRegistrar,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        cleanupTimeoutMillis = PUSH_TOKEN_CLEANUP_TIMEOUT_MILLIS,
        beforeSignOut = {
          recipePreviews.invalidate().join()
          fridgeImageCache.purgeAccount(it)
        })
  }
  /** Treats connectivity that is not known yet as online, like every other offline gate. */
  private val householdEntryGuard: HouseholdEntryGuard by lazy {
    HouseholdEntryGuard(isOnline = { syncStatusHost.syncStatusMonitor.state.value.isOnline })
  }
  private val householdRepository: HouseholdRepository by lazy {
    val lifecycle = com.android.sharemate.model.receipt.ReceiptCacheLifecycle(applicationContext)
    val firestoreRepository = HouseholdRepositoryFirestore(FirebaseFirestore.getInstance())
    com.android.sharemate.model.receipt.ReceiptHouseholdRepository(
        LeftHouseholdFilter(firestoreRepository, firestoreRepository, shareMateApp.leftHouseholds),
        evict = { viewer, home ->
          lifecycle.evict(viewer, home)
          androidx.work.WorkManager.getInstance(applicationContext)
              .cancelAllWorkByTag("receipt-household-$home")
        },
        activate = lifecycle::activate,
        beforeLeave = { owner, home ->
          com.android.sharemate.model.receipt.ReceiptDepartureSync.create(
                  applicationContext, itemRepository)
              .prepare(owner, home)
        })
  }

  private val profileRepository: UserProfileRepository by lazy {
    FirestoreUserProfileRepository(FirebaseFirestore.getInstance())
  }

  private val incidentPhotoRepository by lazy { FirebaseIncidentPhotoRepository.create() }

  private val chatRepository: ChatRepository by lazy {
    FirebaseChatRepository(FirebaseFirestore.getInstance(), incidentPhotoRepository)
  }
  private val pendingActivityStore by lazy { AndroidPendingFridgeActivityStore(applicationContext) }

  private val googleSignIn by lazy { CredentialManagerGoogleSignIn(applicationContext) }
  /** The tracker and the monitor belong to the process, so a rotation keeps them (see the host). */
  private val syncStatusHost: SyncStatusHost
    get() = application as SyncStatusHost

  private val foodImageSelector by lazy { createFoodImageSelector() }

  private val itemRepository: ItemRepository by lazy {
    MonitoredItemRepository(
        shareMateApp.receiptItemImages.wrap(
            FirebaseItemRepository(FirebaseFirestore.getInstance(), currentUser),
            foodImageSelector),
        syncStatusHost.pendingWriteTracker)
  }
  private val memberNameRepository: MemberNameRepository by lazy {
    FirebaseMemberNameRepository(FirebaseFirestore.getInstance())
  }
  private val pseudoRepository: PseudoRepository by lazy {
    FirebasePseudoRepository(FirebaseFirestore.getInstance())
  }
  private val shareMateApp by lazy { application as ShareMateApplication }
  private val expirationPreferencesRepository: ExpirationPreferencesRepository by lazy {
    FirebaseExpirationPreferencesRepository(FirebaseFirestore.getInstance())
  }
  private val expirationPreferencesProvider: ExpirationPreferencesProvider by lazy {
    ExpirationPreferencesProvider(expirationPreferencesRepository)
  }
  private val pushTokenRegistrar: PushTokenRegistrar by lazy {
    PushTokenRegistrarFactory.create(
        DeviceId.getOrCreate(applicationContext),
        FirebaseAuth.getInstance(),
        FirebaseFirestore.getInstance(),
        lazy { FirebaseMessaging.getInstance() })
  }

  private val recipePreviews by lazy { SharedPreferencesRecipePreviews(applicationContext) }
  /** Recipes share the application's connectivity state. Tests can supply a controlled flow. */
  protected open fun recipeConnectivity(): Flow<Boolean?> =
      syncStatusHost.syncStatusMonitor.state.map { it.isOnline }

  private val recipeNetwork by lazy { recipeConnectivity() }

  /** Observes only authoritative membership for recipe and receipt cache invalidation. */
  protected open fun observeCacheMembership(userId: String): Flow<Set<String>> =
      ReceiptMembershipObserver(FirebaseFirestore.getInstance()).observe(userId)

  protected open fun createRecipePreviewStore(
      userId: String,
      householdId: String
  ): RecipePreviewStore = recipePreviews.bind(userId, householdId)

  /** Favourite recipes of [userId] in [householdId], kept on this device. Tests can override it. */
  protected open fun createRecipeFavorites(
      userId: String,
      householdId: String
  ): RecipeFavoritesRepository = shareMateApp.recipeFavoritesFor(userId, householdId)

  /** Binds service requests to the same immutable context as the graph-owned ViewModel. */
  protected open fun createRecipeRepository(userId: String, householdId: String): RecipeRepository {
    val ingredients = RecipeIngredientProvider(itemRepository)
    return FirebaseRecipeRepository(
        { FirebaseFunctions.getInstance(FirebaseRecipeRepository.REGION) },
        RecipeIngredientExpiryProvider(ingredients, expirationPreferencesProvider),
        householdId,
        userId)
  }

  /**
   * Detail access is authenticated by Firebase and checked against this household on the server.
   * [userId] scopes factory overrides to the session; the production callable uses the Firebase
   * SDK's authenticated identity.
   */
  protected open fun createRecipeDetailRepository(
      userId: String,
      householdId: String
  ): RecipeDetailRepository =
      FirebaseRecipeDetailRepository(
          { FirebaseFunctions.getInstance(FirebaseRecipeRepository.REGION) }, householdId)

  /** One request state across tabs, owned and cleared by this session's navigation graph. */
  @Composable
  private fun recipesViewModel(
      navController: NavHostController,
      entry: NavBackStackEntry,
      session: AuthSession,
      household: Household,
  ): RecipesViewModel {
    val owner = remember(entry) { navController.getBackStackEntry(navController.graph.id) }
    return viewModel(
        viewModelStoreOwner = owner,
        factory =
            viewModelFactory {
              initializer {
                RecipesViewModel(
                    createRecipeRepository(session.uid, household.id),
                    previews = createRecipePreviewStore(session.uid, household.id),
                    favorites = createRecipeFavorites(session.uid, household.id))
              }
            })
  }

  protected open fun createFoodImageSelector(): FoodImageSelector = shareMateApp.foodImageSelector

  protected open fun createHouseholdFinanceRepository(): HouseholdFinanceRepository {
    val firestore = FirebaseFirestore.getInstance()
    return FirestoreHouseholdFinanceRepository(firestore, FirestoreSettlementRepository(firestore))
  }

  private val expenseChanges by lazy {
    FirestoreDirectExpenseRepository(FirebaseFirestore.getInstance())
  }

  private val financeRepository by lazy { createHouseholdFinanceRepository() }
  /** Creates the repository that deletes a private household on the server. */
  protected open fun createPrivateHouseholdDeletionRepository():
      PrivateHouseholdDeletionRepository = FirebasePrivateHouseholdDeletionRepository {
    FirebaseFunctions.getInstance(FirebasePrivateHouseholdDeletionRepository.REGION)
  }

  /**
   * Creates the store that remembers the households the server confirmed deleted. Tests replace it
   * with one that answers without leaving the calling thread.
   */
  protected open fun createDeletedHouseholdStore(): DeletedHouseholdStore =
      AndroidDeletedHouseholdStore(applicationContext, Dispatchers.IO)

  private val deletedHouseholdStore by lazy { createDeletedHouseholdStore() }
  private val privateHouseholdDeletionRepository by lazy {
    createPrivateHouseholdDeletionRepository()
  }
  private val expenseRepository by lazy {
    FirebaseExpenseSubmissionRepository.forReceipts(
        FirebaseFirestore.getInstance(),
        FirebaseAuth.getInstance(),
        FirebaseFunctions.getInstance(FirebaseExpenseSubmissionRepository.REGION))
  }

  /** Creates the repository that uploads the photo picked after sign-up or in Settings. */
  protected open fun createProfilePhotoRepository(): ProfilePhotoRepository =
      FirebaseProfilePhotoRepository.create()

  private val profilePhotoRepository by lazy { createProfilePhotoRepository() }
  /**
   * Storage bucket of uploaded profile photos, the only one the members list loads from; null
   * without a Firebase app (as in UI tests), which shows Google photos only.
   */
  private val profilePhotoBucket by lazy {
    FirebaseApp.getApps(this).firstOrNull()?.options?.storageBucket
  }

  /** Creates authenticated receipt observation at the app composition root. */
  protected open fun createReceiptCloudRepository(): ReceiptCloudRepository =
      FirebaseReceiptCloudRepository(applicationContext)

  protected open fun createBarcodeScanner(): BarcodeScanner =
      MlKitBarcodeScanner(applicationContext)

  protected open fun createProductCatalogRepository(): ProductCatalogRepository =
      OpenFoodFactsProductCatalogRepository()

  private val authViewModel: AuthViewModel by viewModels {
    viewModelFactory {
      initializer {
        AuthViewModel(authRepository, authRepository.awaitingSignOut(googleSignIn::clearSession))
      }
    }
  }

  private val notificationPermissionLauncher =
      registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

  private fun observeManualDebtFeedback() {
    val feedback = ManualDebtFeedback(applicationContext)
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.RESUMED) {
        authRepository.session.collectLatest { session ->
          feedback.observe(session?.uid).collect { outcomes ->
            for (outcome in outcomes) {
              if (session?.uid == currentUser.currentUserId() && feedback.claim(outcome)) {
                val message = outcome.message(applicationContext)
                Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
              }
            }
          }
        }
      }
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    observeManualDebtFeedback()
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.RESUMED) {
        chatSendFailures.hasRefusals.collect { pending ->
          if (!pending) return@collect
          chatSendFailures.deliverPending(FirebaseAuth.getInstance().currentUser?.uid) {
            Toast.makeText(applicationContext, R.string.chat_send_error, Toast.LENGTH_LONG).show()
          }
        }
      }
    }
    lifecycleScope.launch {
      authRepository.session.collectLatest { session ->
        recipePreviews.sessionChanged(session?.uid).join()
        if (session != null) {
          val cache = com.android.sharemate.model.receipt.ReceiptCacheLifecycle(applicationContext)
          observeCacheMembership(session.uid)
              .onEach { homes ->
                recipePreviews.membershipChanged(session.uid, homes).join()
                shareMateApp.recipeFavorites.retainHouseholds(session.uid, homes)
                cache.reconcile(session.uid, homes)
              }
              .retryWhen { _, _ ->
                delay(5_000)
                true
              }
              .collect {}
        }
      }
    }
    pendingDeepLinkIntent =
        if (savedInstanceState != null) {
          savedInstanceState.getString(PENDING_DEEP_LINK_URI)?.let {
            Intent(Intent.ACTION_VIEW, Uri.parse(it))
          }
        } else {
          intent.takeIf(Intent::isAppDeepLink)
        }
    // The household gate handles notification links after authenticating and loading membership.
    // Remove the original URI so the NavHost cannot consume it automatically when setting its
    // graph.
    if (intent.isAppDeepLink()) setIntent(Intent(intent).setAction(null).setData(null))
    NotificationChannelRegistrar.from(applicationContext).registerAll()
    NotificationScheduler.schedule(applicationContext)
    setContent {
      val syncStatus by syncStatusHost.syncStatusMonitor.state.collectAsStateWithLifecycle()
      SyncAwareLaunch(syncStatus) {
        AuthHouseholdGate(
            authViewModel,
            authRepository,
            householdRepository,
            profileRepository,
            profilePhotoRepository,
            deletedHouseholdStore,
            householdEntryGuard,
            googleTokenProvider = { googleSignIn.getIdToken(this@MainActivity) },
            modifier =
                Modifier.fillMaxSize().semantics { testTag = C.Tag.main_screen_container }) {
                session,
                household,
                onMembershipChanged,
                onHouseholdDeleted ->
              val manualDebtOwner = LocalViewModelStoreOwner.current
              val expenseFeedback =
                  if (household.canViewBalances(session.uid)) {
                    viewModel<ExpenseChangesViewModel>(
                        key = "expense_changes_${session.uid}_${household.id}",
                        factory =
                            viewModelFactory {
                              initializer { ExpenseChangesViewModel(expenseChanges) }
                            })
                  } else null
              val navController = rememberNavController()
              val recipeOnline by recipeNetwork.collectAsStateWithLifecycle(initialValue = null)
              val deepLinkIntent = pendingDeepLinkIntent
              LaunchedEffect(navController, deepLinkIntent) {
                deepLinkIntent?.let {
                  navController.openDeepLink(it, household.type, household.id) {
                    Toast.makeText(
                            this@MainActivity,
                            R.string.notification_other_household,
                            Toast.LENGTH_SHORT)
                        .show()
                  }
                  if (pendingDeepLinkIntent === it) pendingDeepLinkIntent = null
                }
              }
              val launchVisible = LocalLaunchVisible.current
              LaunchedEffect(launchVisible) {
                if (!launchVisible && NotificationPermission.shouldRequest(this@MainActivity)) {
                  notificationPermissionLauncher.launch(NotificationPermission.PERMISSION)
                }
              }
              LaunchedEffect(session.uid) {
                PushTokenRefreshScheduler.enqueue(applicationContext, token = null)
              }
              DisposableEffect(navController) {
                onDispose {
                  // Session/household teardown cancels the retained fridge's image lookups.
                  if (!isChangingConfigurations) {
                    clearFridgeNavigation(navController)
                  }
                }
              }
              val currentDestination =
                  navController.currentBackStackEntryAsState().value?.destination
              val onFridge = currentDestination?.hasRoute(AppRoutes.Fridge::class) == true
              val transitions = remember { ScreenTransitions() }
              DisposableEffect(navController, transitions) {
                val detach = transitions.attach(navController)
                onDispose { detach() }
              }
              LaunchedEffect(transitions.heldTab) { transitions.releaseHeldTab() }
              val addItemMenu: AddItemMenuViewModel =
                  viewModel(key = "add_item_menu_${session.uid}_${household.id}")
              val addItemRequest by addItemMenu.request.collectAsStateWithLifecycle()
              val addItemSheetOpen by addItemMenu.isSheetOpen.collectAsStateWithLifecycle()
              if (addItemSheetOpen) {
                AddItemSheet(
                    onChoose = { navController.startAddItem(it, addItemMenu, transitions) },
                    onDismiss = addItemMenu::dismissSheet)
              }
              // The fridge is the start screen, so it stays below every tab and its form can open
              // over any of them.
              val fridgeEntry = navController.rememberFridgeEntry()
              if (fridgeEntry != null) {
                CompositionLocalProvider(LocalViewModelStoreOwner provides fridgeEntry) {
                  AddItemHost(
                      viewModel = fridgeViewModel(fridgeEntry, session, household),
                      request = addItemRequest,
                      onRequestHandled = addItemMenu::requestHandled,
                      overOtherTab = !onFridge,
                      onSaved = { navController.selectTab(TopLevelDestination.FRIDGE) })
                }
              }
              if (currentDestination != null && !onFridge) {
                ReportLaunch(LaunchStage.DESTINATION, LaunchStatus.READY)
              }
              Scaffold(
                  modifier =
                      Modifier.fillMaxSize().semantics { testTag = C.Tag.main_screen_container },
                  topBar = { SyncStatusBanner(LocalSyncStatus.current) },
                  bottomBar = {
                    if (TopLevelDestination.showsBottomBar(currentDestination)) {
                      AppBottomBar(
                          selected =
                              transitions.heldTab ?: TopLevelDestination.owning(currentDestination),
                          tabs = TopLevelDestination.bottomBarFor(household.type),
                          onSelect = navController::selectTab,
                          onAdd = addItemMenu::openSheet)
                    }
                  },
              ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = AppRoutes.FridgeTab,
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    enterTransition = transitions.enter,
                    exitTransition = transitions.exit,
                ) {
                  tabGraph(TopLevelDestination.FRIDGE) {
                    screen<AppRoutes.Fridge> { entry ->
                      val fridgeViewModel = fridgeViewModel(entry, session, household)
                      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val recipes = recipesViewModel(navController, entry, session, household)
                        LaunchedEffect(recipes, recipeOnline) {
                          recipes.connectivityChanged(recipeOnline)
                        }
                        FridgeScreen(
                            viewModel = fridgeViewModel,
                            householdName = household.name,
                            headerTrailing = {
                              ProfileEntry(
                                  photoUrl = session.photoUrl,
                                  onClick = {
                                    navController.navigate(AppRoutes.Settings) {
                                      launchSingleTop = true
                                    }
                                  })
                            })
                      }
                    }
                  }
                  tabGraph(TopLevelDestination.RECIPES) {
                    screen<AppRoutes.Recipes> { entry ->
                      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val recipes = recipesViewModel(navController, entry, session, household)
                        LaunchedEffect(recipes, recipeOnline) {
                          recipes.connectivityChanged(recipeOnline)
                        }
                        RecipesScreen(
                            recipes,
                            onSignIn = authViewModel::signOut,
                            onAccess = onMembershipChanged,
                            onRecipeSelected = { id ->
                              recipeDetailRoute(id)?.let { route ->
                                navController.navigate(route) { launchSingleTop = true }
                              }
                            })
                      }
                    }
                    screen<AppRoutes.RecipeDetail> { entry ->
                      val route = entry.toRoute<AppRoutes.RecipeDetail>()
                      val suggestions = recipesViewModel(navController, entry, session, household)
                      val fridge = fridgeEntry?.let { fridgeViewModel(it, session, household) }
                      val detail: RecipeDetailViewModel =
                          viewModel(
                              viewModelStoreOwner = entry,
                              key = recipeDetailViewModelKey(session.uid, household.id),
                              factory =
                                  viewModelFactory {
                                    initializer {
                                      val store =
                                          createRecipePreviewStore(session.uid, household.id)
                                      RecipeDetailViewModel(
                                          createRecipeDetailRepository(session.uid, household.id),
                                          invalidations = store.invalidations,
                                          invalidatePreviews = { reason ->
                                            suggestions.accessRevoked(reason)
                                            store.clear()
                                          },
                                          favorites =
                                              createRecipeFavorites(session.uid, household.id),
                                          cooking =
                                              recipeCooking(
                                                  fridge, suggestions, session, household))
                                    }
                                  })
                      LaunchedEffect(detail, route.id) {
                        detail.connectivityChanged(recipeOnline)
                        detail.open(route.id)
                      }
                      LaunchedEffect(detail, recipeOnline) {
                        detail.connectivityChanged(recipeOnline)
                      }
                      DisposableEffect(detail) {
                        onDispose { if (!isChangingConfigurations) detail.leave() }
                      }
                      RecipeDetailScreen(
                          detail,
                          onBack = { navController.leave(route) },
                          onSignIn = authViewModel::signOut,
                          onAccess = onMembershipChanged)
                    }
                  }
                  tabGraph(TopLevelDestination.RECEIPTS) {
                    screen<AppRoutes.Receipts> {
                      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ReceiptsScreen(
                            itemRepository,
                            session.uid,
                            household.id,
                            household.type == FridgeType.SHARED,
                            showBalances = household.canViewBalances(session.uid),
                            onOpenBalances = { navController.navigate(AppRoutes.Balances) },
                            expenseRepository = expenseRepository,
                            financeRepository = financeRepository,
                            receiptCloudRepository = remember { createReceiptCloudRepository() },
                            profileRepository = profileRepository,
                            profilePhotoBucket = profilePhotoBucket,
                            barcodeScanner = remember { createBarcodeScanner() },
                            productCatalogRepository =
                                remember { createProductCatalogRepository() },
                            categorySuggester = shareMateApp.foodCatalog,
                            scanReceiptRequested = addItemRequest == AddItemMethod.RECEIPT,
                            onScanReceiptRequestHandled = {
                              addItemMenu.requestHandled(AddItemMethod.RECEIPT)
                            },
                            onScanReceiptCancelled = {
                              navController.cancelAddItem(addItemMenu, transitions)
                            },
                            expenseRecordings = shareMateApp.expenseRecordings,
                            foodDefaults = shareMateApp.foodCatalog,
                            onBack = { navController.leave(AppRoutes.Receipts) })
                      }
                    }
                    screen<AppRoutes.Balances> {
                      val context = LocalContext.current
                      val manualDebts = remember(context) { WorkManagerManualDebtQueue(context) }
                      val creditorExpenses = remember {
                        FirestoreDirectExpenseRepository(FirebaseFirestore.getInstance())
                      }
                      BalancesRoute(
                          financeRepository,
                          householdRepository,
                          authRepository,
                          household,
                          session.uid,
                          profileRepository,
                          creditorExpenses = creditorExpenses,
                          manualDebts = manualDebts,
                          manualDebtOwner = manualDebtOwner,
                          expenseChanges = expenseFeedback,
                          onBack = { navController.leave(AppRoutes.Balances) })
                    }
                  }
                  // A private fridge has no chat: no tab, no route, so a chat deep link opens the
                  // fridge instead of a screen whose reads and writes the rules refuse.
                  if (TopLevelDestination.CHAT.isAvailableIn(household.type)) {
                    tabGraph(TopLevelDestination.CHAT) {
                      screen<AppRoutes.Chat> {
                        val foregroundChat = shareMateApp.foregroundChat
                        LifecycleResumeEffect(session.uid, household.id) {
                          val hideChat = foregroundChat.show(session.uid, household.id)
                          onPauseOrDispose { hideChat() }
                        }
                        val chatViewModel: ChatViewModel =
                            viewModel(
                                key = "chat_${session.uid}_${household.id}",
                                factory =
                                    viewModelFactory {
                                      initializer {
                                        ChatViewModel(
                                            chatRepository,
                                            household.id,
                                            session.uid,
                                            session.displayName
                                                ?: getString(R.string.chat_default_sender_name),
                                            chatSendFailures,
                                            profileRepository,
                                            profilePhotoBucket,
                                            incidentPhotoRepository,
                                            nowMillis = SystemClock::elapsedRealtime)
                                      }
                                    })
                        ChatScreen(
                            chatViewModel,
                            householdName = household.name,
                            memberCount = household.memberIds.size,
                            onReportIncident = {
                              navController.navigate(AppRoutes.IncidentReport) {
                                launchSingleTop = true
                              }
                            })
                      }
                      screen<AppRoutes.IncidentReport> {
                        IncidentReportRoute(
                            isOnline = LocalSyncStatus.current.isOnline,
                            // One sender per form, so a retry can reuse the uploaded photo.
                            sender =
                                remember(household.id, session.uid) {
                                  ChatIncidentReportSender(
                                      incidentPhotoRepository,
                                      chatRepository,
                                      household.id,
                                      session.uid,
                                      session.displayName
                                          ?: getString(R.string.chat_default_sender_name))
                                },
                            onBack = { navController.leave(AppRoutes.IncidentReport) },
                            // Leaves only this form, so a second call after rotation does nothing.
                            onSent = { navController.leave(AppRoutes.IncidentReport) })
                      }
                    }
                  }
                  tabGraph(AppSection.Settings) {
                    screen<AppRoutes.Settings> {
                      val leaveViewModel: LeaveHouseholdViewModel =
                          viewModel(
                              key = "leave_household_${household.id}",
                              factory =
                                  viewModelFactory {
                                    initializer {
                                      LeaveHouseholdViewModel(
                                          LeaveHouseholdAction(householdRepository),
                                          authRepository) {
                                            fridgeImageCache.purgeHousehold(it, household.id)
                                          }
                                    }
                                  })
                      val deleteViewModel: DeletePrivateHouseholdViewModel =
                          viewModel(
                              key = "delete_private_household_${household.id}",
                              factory =
                                  viewModelFactory {
                                    initializer {
                                      DeletePrivateHouseholdViewModel(
                                          household.id,
                                          privateHouseholdDeletionRepository,
                                          authRepository)
                                    }
                                  })
                      val leaveState by leaveViewModel.state.collectAsStateWithLifecycle()
                      val deleteState by deleteViewModel.state.collectAsStateWithLifecycle()
                      // Leaving a private household deletes it; a shared one is only left.
                      val deletesOnLeave = household.type == FridgeType.PRIVATE
                      val settingsViewModel: SettingsViewModel =
                          viewModel(
                              key = "settings_${session.uid}_${household.id}",
                              factory =
                                  viewModelFactory {
                                    initializer {
                                      SettingsViewModel(
                                          authRepository,
                                          householdRepository,
                                          pseudoRepository,
                                          household)
                                    }
                                  })
                      val settingsState by settingsViewModel.state.collectAsStateWithLifecycle()
                      val settingsScope = rememberCoroutineScope()
                      SettingsScreen(
                          state = settingsState,
                          leaveState = if (deletesOnLeave) deleteState else leaveState,
                          onLeaveHousehold =
                              if (deletesOnLeave) deleteViewModel::requestDelete
                              else leaveViewModel::requestLeave,
                          onCancelLeave =
                              if (deletesOnLeave) deleteViewModel::cancel
                              else leaveViewModel::cancel,
                          onConfirmLeave =
                              if (deletesOnLeave) deleteViewModel::confirmDelete
                              else leaveViewModel::confirmLeave,
                          onLeft =
                              if (deletesOnLeave) {
                                { onHouseholdDeleted(household.id) }
                              } else {
                                onMembershipChanged
                              },
                          onShowMembers = {
                            navController.navigate(AppRoutes.HouseholdMembers) {
                              launchSingleTop = true
                            }
                          },
                          onSwitchGoogleAccount = {
                            settingsScope.launch {
                              settingsViewModel.switchGoogleAccount {
                                googleSignIn.getIdToken(this@MainActivity)
                              }
                            }
                          },
                          onSignOut = authViewModel::signOut,
                          onOpenNotificationSettings = {
                            navController.navigate(AppRoutes.NotificationSettings)
                          },
                          onEditProfile = {
                            navController.navigate(AppRoutes.EditProfile) { launchSingleTop = true }
                          },
                          onBack = { navController.leave(AppRoutes.Settings) })
                    }
                    screen<AppRoutes.EditProfile> {
                      val editProfileViewModel: EditProfileViewModel =
                          viewModel(
                              key = ScreenViewModelKeys.editProfile(session.uid),
                              factory =
                                  viewModelFactory {
                                    initializer {
                                      EditProfileViewModel(
                                          authRepository,
                                          pseudoRepository,
                                          profilePhotoRepository,
                                          AndroidPersonalPhotoFiles(applicationContext))
                                    }
                                  })
                      val editProfileState by
                          editProfileViewModel.state.collectAsStateWithLifecycle()
                      val photoCamera = profilePhotoCamera()
                      EditProfileScreen(
                          state = editProfileState,
                          onPseudoChanged = editProfileViewModel::updatePseudo,
                          onSavePseudo = editProfileViewModel::savePseudo,
                          onRetryLoadPseudo = editProfileViewModel::retryLoadPseudo,
                          onChangePhoto = photoCamera::open,
                          onRetryPhotoUpload = editProfileViewModel::retryPhotoUpload,
                          // Leaves only this page, even if Back is tapped twice.
                          onBack = { navController.leave(AppRoutes.EditProfile) })
                      ProfilePhotoPicker(
                          onPhotoConfirmed = editProfileViewModel::changePhoto,
                          camera = photoCamera,
                          title = R.string.settings_change_photo)
                    }
                    screen<AppRoutes.HouseholdMembers> {
                      // Scoped to this screen, so the members listener stops when it is closed.
                      val membersViewModel: HouseholdMembersViewModel =
                          viewModel(
                              factory =
                                  viewModelFactory {
                                    initializer {
                                      HouseholdMembersViewModel(
                                          profileRepository,
                                          household.id,
                                          session.uid,
                                          profilePhotoBucket)
                                    }
                                  })
                      val membersState by membersViewModel.state.collectAsStateWithLifecycle()
                      HouseholdMembersScreen(
                          state = membersState,
                          onRetry = membersViewModel::retry,
                          // Leaves only this screen, even if Back is tapped twice.
                          onBack = { navController.leave(AppRoutes.HouseholdMembers) })
                    }
                    screen<AppRoutes.NotificationSettings> {
                      val notificationViewModel: NotificationSettingsViewModel =
                          viewModel(
                              key = ScreenViewModelKeys.notificationSettings(session.uid),
                              factory =
                                  viewModelFactory {
                                    initializer {
                                      NotificationSettingsViewModel(
                                          expirationPreferencesRepository,
                                          shareMateApp.notificationPreferences,
                                          session.uid)
                                    }
                                  })
                      val notificationState by
                          notificationViewModel.state.collectAsStateWithLifecycle()
                      NotificationSettingsScreen(
                          state = notificationState,
                          isSystemAllowed = rememberSystemNotificationsAllowed(),
                          onBack = { navController.leave(AppRoutes.NotificationSettings) },
                          onOpenSystemSettings = {
                            openSystemNotificationSettings(this@MainActivity)
                          },
                          onNotificationTypesChange =
                              notificationViewModel::setNotificationTypesEnabled,
                          onSoonDaysChange = notificationViewModel::setSoonDays,
                          onSoonRepeatChange = notificationViewModel::setSoonRepeatDays,
                          onExpiredRepeatChange = notificationViewModel::setExpiredRepeatDays,
                          onRetryLoad = notificationViewModel::retryLoad)
                    }
                  }
                }
              }
            }
      }
    }
  }

  /**
   * Finds a recipe's food in [fridge] and marks it as eaten through the fridge's own status change,
   * so the chat activity and refusal messages are those of eating from the fridge. The matched
   * names stay known for the open details when [suggestions] goes offline. Nothing is found when
   * the fridge screen is not in the back stack.
   */
  private fun recipeCooking(
      fridge: FridgeViewModel?,
      suggestions: RecipesViewModel,
      session: AuthSession,
      household: Household,
  ): RecipeCooking {
    if (fridge == null) return NoRecipeCooking
    return FridgeRecipeCooking(
        items = fridge.uiState.map { it.items }.distinctUntilChanged(),
        householdId = household.id,
        userId = session.uid,
        matchedNames = { id -> suggestions.matchedIngredients(id).keepingLastKnown() },
        markItemEaten = { id -> fridge.setItemStatus(id, ItemStatus.EATEN) })
  }

  /** The fridge's ViewModel, kept by [owner], the fridge screen's entry, for its whole life. */
  @Composable
  private fun fridgeViewModel(
      owner: ViewModelStoreOwner,
      session: AuthSession,
      household: Household,
  ): FridgeViewModel =
      viewModel(
          viewModelStoreOwner = owner,
          key = "fridge_${session.uid}_${household.id}",
          factory =
              viewModelFactory {
                initializer {
                  FridgeViewModel(
                      itemRepository = itemRepository,
                      refusalExplainer =
                          RefusedWriteExplainer(itemRepository, REFUSAL_READ_TIMEOUT_MS),
                      userId = session.uid,
                      householdId = household.id,
                      fridgeType = household.type,
                      foodImageSelector = foodImageSelector,
                      barcodeScanner = createBarcodeScanner(),
                      productCatalogRepository = createProductCatalogRepository(),
                      categorySuggester = shareMateApp.foodCatalog,
                      photoStorage = FirebasePersonalPhotoRepository.create(),
                      photoFiles = AndroidPersonalPhotoFiles(applicationContext),
                      photoCache = fridgeImageCache.session(session.uid, household.id),
                      foodDefaults = shareMateApp.foodCatalog,
                      expirationPreferences = expirationPreferencesProvider,
                      pseudoRepository = pseudoRepository,
                      memberNameRepository = memberNameRepository,
                      currentUserDisplayName = session.displayName,
                      chatRepository = chatRepository,
                      pendingActivityStore = pendingActivityStore,
                      activitySenderName =
                          session.displayName
                              ?: session.email
                              ?: getString(R.string.chat_default_sender_name))
                }
              })

  public override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    if (intent.isAppDeepLink()) {
      pendingDeepLinkIntent = intent
    } else {
      setIntent(intent)
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    pendingDeepLinkIntent?.dataString?.let { outState.putString(PENDING_DEEP_LINK_URI, it) }
    super.onSaveInstanceState(outState)
  }

  private companion object {
    val chatSendFailures = ChatSendFailures()

    const val PENDING_DEEP_LINK_URI = "pending_deep_link_uri"
    var processImageCache: FridgeImageCache? = null

    /** Longest wait for the push token removal at sign-out, so an offline sign-out still ends. */
    const val PUSH_TOKEN_CLEANUP_TIMEOUT_MILLIS = 3_000L
  }
}

private fun Intent.isAppDeepLink(): Boolean =
    action == Intent.ACTION_VIEW &&
        data?.scheme == AppDeepLinks.SCHEME &&
        data?.host == AppDeepLinks.HOST

internal fun clearFridgeNavigation(navController: NavHostController) {
  val fridgeEntry =
      try {
        navController.getBackStackEntry(AppRoutes.Fridge)
      } catch (_: IllegalArgumentException) {
        null
      }
  if (fridgeEntry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.CREATED) == true) {
    fridgeEntry.viewModelStore.clear()
  }
  // Destination-owned detail requests must also stop during session/household teardown.
  navController.currentBackStackEntry
      ?.takeIf { it.destination.hasRoute<AppRoutes.RecipeDetail>() }
      ?.takeIf { it.lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED) }
      ?.viewModelStore
      ?.clear()
  // Graph-owned requests must stop even if Navigation retains entries during a transition.
  val graphEntry =
      try {
        navController.getBackStackEntry(navController.graph.id)
      } catch (_: IllegalArgumentException) {
        null
      }
  if (graphEntry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.CREATED) == true) {
    graphEntry.viewModelStore.clear()
  }
  // Only the sections in the graph: a private fridge registers no chat graph.
  AppSection.all
      .filter { navController.graph.findNode(it.graph) != null }
      .forEach { navController.clearBackStack(it.graph) }
  navController.popBackStack(navController.graph.id, inclusive = true)
}
