package com.example.feature.navigation

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.core.common.VaultServiceLocator
import com.example.domain.model.VaultStatus
import com.example.domain.repository.VaultSecurityRepository
import com.example.feature.auth.AuthScreen
import com.example.feature.auth.AuthViewModel
import com.example.feature.common.VaultSurfaceCard
import com.example.feature.common.VaultoraEmblemLogo
import com.example.feature.home.VaultHomeScreen
import com.example.feature.home.VaultHomeViewModel
import com.example.feature.onboarding.SetupVaultScreen
import com.example.feature.onboarding.SetupVaultViewModel
import com.example.feature.onboarding.WelcomeScreen
import com.example.feature.recovery.RecoveryScreen
import com.example.feature.recovery.RecoveryViewModel
import kotlinx.coroutines.CancellationException

object VaultRoutes {
    const val WELCOME = "welcome"
    const val SETUP = "setup"
    const val AUTH = "auth"
    const val RECOVERY = "recovery"
    const val VAULT_HOME = "vault_home"
}

sealed interface VaultRootUiState {
    data object Loading : VaultRootUiState
    data class Error(val message: String) : VaultRootUiState
    data class Ready(val status: VaultStatus) : VaultRootUiState
}

@Composable
fun VaultAppRoot(
    activity: FragmentActivity?,
    modifier: Modifier = Modifier,
    repositoryProvider: ((Context) -> VaultSecurityRepository)? = null
) {
    val context = LocalContext.current.applicationContext
    val panicLock = remember { VaultServiceLocator.panicLock }

    var retryAttempt by remember { mutableIntStateOf(0) }
    var rootUiState by remember { mutableStateOf<VaultRootUiState>(VaultRootUiState.Loading) }

    LaunchedEffect(retryAttempt, repositoryProvider) {
        rootUiState = VaultRootUiState.Loading
        try {
            val repo = repositoryProvider?.invoke(context)
                ?: VaultServiceLocator.provideSecurityRepository(context)
            repo.observeVaultStatus().collect { status ->
                rootUiState = VaultRootUiState.Ready(status)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            rootUiState = VaultRootUiState.Error(
                message = "خطا در راه‌اندازی پایگاه‌داده یا هسته امنیتی والتورا رخ داد. لطفاً دوباره تلاش کنید."
            )
        }
    }

    when (val state = rootUiState) {
        VaultRootUiState.Loading -> {
            VaultRootLoadingView(modifier = modifier)
        }
        is VaultRootUiState.Error -> {
            VaultRootErrorView(
                message = state.message,
                onRetry = { retryAttempt++ },
                modifier = modifier
            )
        }
        is VaultRootUiState.Ready -> {
            VaultNavigationHost(
                activity = activity,
                vaultStatus = state.status,
                panicLockEpochFlow = panicLock.panicEpoch,
                sessionKey = retryAttempt,
                modifier = modifier
            )
        }
    }
}

@Composable
private fun VaultNavigationHost(
    activity: FragmentActivity?,
    vaultStatus: VaultStatus,
    panicLockEpochFlow: kotlinx.coroutines.flow.StateFlow<Long>,
    sessionKey: Int,
    modifier: Modifier = Modifier
) {
    val startDest = remember(sessionKey) { resolveTargetRoute(vaultStatus) }
    val navController = rememberNavController()
    val panicEpoch by panicLockEpochFlow.collectAsStateWithLifecycle()
    var lastHandledPanicEpoch by remember(sessionKey) { mutableLongStateOf(panicEpoch) }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // Enforce Panic Lock backstack wipe immediately when panicEpoch advances
    LaunchedEffect(panicEpoch, currentRoute) {
        if (panicEpoch > lastHandledPanicEpoch) {
            lastHandledPanicEpoch = panicEpoch
            val target = if (vaultStatus.isInitialized && vaultStatus.setupCompleted) {
                VaultRoutes.AUTH
            } else {
                VaultRoutes.WELCOME
            }
            if (currentRoute != target) {
                navController.navigate(target) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    // Automatically enforce lock/unlock route transitions (e.g. AutoLock on foreground/background)
    LaunchedEffect(
        vaultStatus.isInitialized,
        vaultStatus.setupCompleted,
        vaultStatus.isUnlocked,
        currentRoute
    ) {
        val activeRoute = currentRoute ?: return@LaunchedEffect
        val ready = vaultStatus.isInitialized && vaultStatus.setupCompleted
        when {
            !ready && activeRoute != VaultRoutes.WELCOME && activeRoute != VaultRoutes.SETUP -> {
                navController.navigate(VaultRoutes.WELCOME) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            }
            ready && !vaultStatus.isUnlocked &&
                (activeRoute == VaultRoutes.VAULT_HOME || activeRoute == VaultRoutes.WELCOME) -> {
                navController.navigate(VaultRoutes.AUTH) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            }
            ready && vaultStatus.isUnlocked &&
                (activeRoute == VaultRoutes.AUTH || activeRoute == VaultRoutes.WELCOME) -> {
                navController.navigate(VaultRoutes.VAULT_HOME) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDest,
        modifier = modifier.fillMaxSize()
    ) {
        composable(VaultRoutes.WELCOME) {
            WelcomeScreen(
                onCreateVaultClick = {
                    navController.navigate(VaultRoutes.SETUP) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(VaultRoutes.SETUP) {
            val vm: SetupVaultViewModel = viewModel()
            SetupVaultScreen(
                viewModel = vm,
                onBackToWelcome = {
                    navController.popBackStack()
                },
                onSetupCompleted = {
                    navController.navigate(VaultRoutes.VAULT_HOME) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(VaultRoutes.AUTH) {
            val vm: AuthViewModel = viewModel()
            AuthScreen(
                viewModel = vm,
                activity = activity,
                onForgotPasswordClick = {
                    navController.navigate(VaultRoutes.RECOVERY) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(VaultRoutes.RECOVERY) {
            val vm: RecoveryViewModel = viewModel()
            RecoveryScreen(
                viewModel = vm,
                onCancelRecovery = {
                    navController.popBackStack()
                },
                onRecoveryCompleted = {
                    navController.navigate(VaultRoutes.VAULT_HOME) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(VaultRoutes.VAULT_HOME) {
            val vm: VaultHomeViewModel = viewModel()
            VaultHomeScreen(
                viewModel = vm,
                activity = activity
            )
        }
    }
}

@Composable
private fun VaultRootLoadingView(modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("vault_root_loading"),
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.background,
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.14f),
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
                .padding(innerPadding)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                VaultoraEmblemLogo(
                    size = 96.dp,
                    animatedGlow = true
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "والتورا",
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "در حال راه‌اندازی هسته امنیتی...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
                CircularProgressIndicator(
                    modifier = Modifier.size(30.dp),
                    strokeWidth = 3.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun VaultRootErrorView(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("vault_root_error"),
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(innerPadding)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            VaultSurfaceCard(
                modifier = Modifier.widthIn(max = 460.dp),
                isDanger = true,
                contentPadding = 24.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(MaterialTheme.colorScheme.errorContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Text(
                        text = "خطا در آماده‌سازی گاوصندوق",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Button(
                        onClick = onRetry,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("vault_root_retry_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("تلاش مجدد", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

internal fun resolveTargetRoute(status: VaultStatus): String = when {
    !status.isInitialized || !status.setupCompleted -> VaultRoutes.WELCOME
    status.isUnlocked -> VaultRoutes.VAULT_HOME
    else -> VaultRoutes.AUTH
}
