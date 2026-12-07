package com.example.kazumispatial.p66caffa2.content

import android.content.Context
import android.util.Log
import android.view.Surface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.kazumispatial.p66caffa2.R
import com.example.kazumispatial.p66caffa2.video.StereoPlaybackState
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.SortAsUIElementComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.VideoComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.SurfaceRenderTexture
import com.pico.spatial.core.ecs.resource.VideoMaterial
import com.pico.spatial.core.ecs.video.VideoDimensionMode
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.ArrowLeft
import com.pico.spatial.ui.design.icons.outlined.ArrowLongLeft
import com.pico.spatial.ui.design.icons.outlined.ArrowLongRight
import com.pico.spatial.ui.design.icons.outlined.Collapse
import com.pico.spatial.ui.design.icons.outlined.Crop
import com.pico.spatial.ui.design.icons.outlined.Ellipsis
import com.pico.spatial.ui.design.icons.outlined.Expand
import com.pico.spatial.ui.design.icons.outlined.EyeSlash
import com.pico.spatial.ui.design.icons.outlined.PlayerPause
import com.pico.spatial.ui.design.icons.outlined.PlayerPlay
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.layout.DepthAlignment
import com.pico.spatial.ui.foundation.layout.alignDepth
import com.pico.spatial.ui.foundation.layout.offset
import com.pico.spatial.ui.foundation.layout.requiredDepth
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.LocalWindowContainerParamsUpdater
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.StageStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

internal const val SHARED_WINDOW_ID = "KazumiSpatialShared"
internal const val CINEMA_STAGE_ID = "KazumiSpatialCinema"
private const val SHARED_VIDEO_LIFT_METERS = 0.002f
private const val CINEMA_CONTROLS_SCALE = 1.25f
private const val CINEMA_CONTROLS_ID = "cinemaPlaybackControls"
private const val CINEMA_DANMAKU_ID = "cinemaDanmaku"
private const val CINEMA_SUBTITLES_ID = "cinemaSubtitles"
private const val CINEMA_PREFERENCES = "cinema_screen"
private const val CURVED_SCREEN = "curved"
private const val THEATER_BACKDROP = "theater_backdrop"
private const val THEATER_THEME = "theater_theme"
private const val VIDEO_AMBIENT_LIGHT = "video_ambient_light"
private const val SPATIAL_DANMAKU = "spatial_danmaku"

@Composable
internal fun HomePage(
    session: PlaybackSession,
    features: PlaybackFeatures? = null,
    onChangeSource: (() -> Unit)? = null,
    onOpenCatalog: (() -> Unit)? = null,
) {
    val screen = rememberVideoScreen(session, VideoSpace.Shared)
    val density = LocalDensity.current
    var viewportSize by remember(screen) { mutableStateOf(IntSize.Zero) }
    val converter = LocalPhysicalLengthConverter.current
    val navigator = LocalSpatialNavigator.current
    val windowParams = LocalWindowContainerParamsUpdater.current
    val scope = rememberCoroutineScope()
    val screenLayout = rememberVideoScreenLayout(VideoSpace.Shared)
    var opening by remember { mutableStateOf(false) }
    var navigationStatus by remember { mutableIntStateOf(0) }
    var layoutFailed by remember(screen) { mutableStateOf(false) }
    var controlsVisible by remember(screen) { mutableStateOf(true) }
    LaunchedEffect(windowParams, controlsVisible) {
        windowParams.toggleMaterialBackground(controlsVisible)
    }

    fun enterCinema() {
        session.beginQaSpaceSwitch(VideoSpace.Cinema)
        opening = true
        navigationStatus = 0
        scope.launch {
            try {
                when (val result = navigator.openStage(CINEMA_STAGE_ID, StageStyle.Full)) {
                    OpenStageResult.Allowed -> Unit
                    OpenStageResult.NotAllowed -> {
                        session.cancelQaSpaceSwitch(VideoSpace.Cinema)
                        navigationStatus = R.string.poc_cinema_not_allowed
                    }
                    is OpenStageResult.Error -> {
                        session.cancelQaSpaceSwitch(VideoSpace.Cinema)
                        Log.w(PLAYBACK_TAG, "Cinema Stage failed to open: ${result.code}")
                        navigationStatus = R.string.poc_cinema_open_failed
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: RuntimeException) {
                session.cancelQaSpaceSwitch(VideoSpace.Cinema)
                Log.w(PLAYBACK_TAG, "Cinema Stage could not open", error)
                navigationStatus = R.string.poc_cinema_open_failed
            } finally {
                opening = false
            }
        }
    }

    val sharedTitle = stringResource(R.string.poc_shared)
    val playerWidth = if (viewportSize.width > 0) {
        with(density) { viewportSize.width.toDp().coerceAtLeast(360.dp) }
    } else {
        Dp.Infinity
    }
    val placement = screenLayout.layout.placement
    Column(
        modifier = Modifier.fillMaxSize().semantics { paneTitle = sharedTitle }
            .padding(if (controlsVisible) 8.dp else 0.dp),
        horizontalAlignment = when (placement) {
            VideoPlacement.Left -> AbsoluteAlignment.Left
            VideoPlacement.Center -> Alignment.CenterHorizontally
            VideoPlacement.Right -> AbsoluteAlignment.Right
        },
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        if (controlsVisible) {
            PlaybackHeading(session, screen, features, playerWidth, onOpenCatalog)
            if (onOpenCatalog == null) AppLanguageControl()
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
            val layout = screenLayout.layout
            val fitted = layout.fitShared(maxWidth.value, maxHeight.value, session.videoAspectRatio)
                ?: return@BoxWithConstraints
            val width = fitted.width.dp
            val height = fitted.height.dp
            val measured = with(density) {
                fitVideoScreen(viewportSize.width.toDp().value, viewportSize.height.toDp().value, session.videoAspectRatio)
            } ?: fitted
            val widthMeters = converter.dpToLength(measured.width.dp, LengthUnit.Meters)
            val heightMeters = converter.dpToLength(measured.height.dp, LengthUnit.Meters)
            val alignment = when (placement) {
                VideoPlacement.Left -> AbsoluteAlignment.CenterLeft
                VideoPlacement.Center -> Alignment.Center
                VideoPlacement.Right -> AbsoluteAlignment.CenterRight
            }
            Box(
                modifier = Modifier.align(alignment).size(width, height)
                    .alignDepth(DepthAlignment.DepthBack).clipToBounds().onSizeChanged { viewportSize = it },
            ) {
                key(screen) {
                    SpatialView(
                        modifier = Modifier.matchParentSize().requiredDepth(0.dp),
                        initial = { content, _ ->
                            screen.create(session, widthMeters, heightMeters)?.let { video ->
                                video.components.set(TransformComponent().apply {
                                    setPosition(Vector3(0f, 0f, SHARED_VIDEO_LIFT_METERS))
                                })
                                // Keep normal UI ahead of the video in the renderer's sort order.
                                video.components.set(SortAsUIElementComponent(distanceBias = -0.1f))
                                content.addEntity(video)
                            }
                        },
                        update = { _, _ ->
                            if (screen.ready) {
                                layoutFailed = !screen.setGeometry(widthMeters, heightMeters, curved = false)
                            }
                        },
                    )
                }
                if (controlsVisible) {
                    if (screen.ready) {
                        // The video mesh is lifted off the panel, so its overlays need their own front layer.
                        Box(Modifier.matchParentSize().offset(z = 8.dp)) {
                            if (features?.danmakuEnabled == true) {
                                DanmakuOverlay(session, features.danmaku, Modifier.matchParentSize())
                            }
                            SubtitleOverlay(session.subtitleLines, Modifier.matchParentSize())
                        }
                    }
                } else {
                    Box(Modifier.matchParentSize().restorePlaybackControls { controlsVisible = true })
                }
            }
        }

        if (controlsVisible) {
            if (layoutFailed) Text(stringResource(R.string.screen_layout_failed))
            PlaybackToolbar(
                session = session,
                screen = screen,
                features = features,
                screenLayout = screenLayout,
                onChangeSource = onChangeSource,
                contentWidth = playerWidth,
                modeEnabled = screen.ready && !opening,
                modeOpening = opening,
                onChangeMode = ::enterCinema,
                onHideControls = { controlsVisible = false },
            )
            if (navigationStatus != 0) Text(stringResource(navigationStatus))
        }
    }
}

@Composable
internal fun CinemaPage(
    session: PlaybackSession,
    features: PlaybackFeatures? = null,
    onChangeSource: (() -> Unit)? = null,
) {
    val screen = rememberVideoScreen(session, VideoSpace.Cinema)
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) { context.getSharedPreferences(CINEMA_PREFERENCES, Context.MODE_PRIVATE) }
    val converter = LocalPhysicalLengthConverter.current
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val screenLayout = rememberVideoScreenLayout(VideoSpace.Cinema)
    var closing by remember { mutableStateOf(false) }
    var closeFailed by remember { mutableStateOf(false) }
    var controlsVisible by remember(screen) { mutableStateOf(true) }
    var sharedMinimized by remember(screen) { mutableStateOf(false) }
    var curved by remember(screen) { mutableStateOf(false) }
    var shapeFailed by remember(screen) { mutableStateOf(false) }
    var themeHost by remember(screen) { mutableStateOf<CinemaThemeHost?>(null) }
    var viewerAnchor by remember(screen) { mutableStateOf<Entity?>(null) }
    var recenterRequest by remember(screen) { mutableIntStateOf(0) }
    var recenterFailed by remember(screen) { mutableStateOf(false) }
    var themeFailed by remember(screen) { mutableStateOf(false) }
    var requestedTheme by remember(preferences) {
        mutableStateOf(
            CinemaTheme.restore(
                preferences.getString(THEATER_THEME, null),
                preferences.getBoolean(THEATER_BACKDROP, false).takeIf { preferences.contains(THEATER_BACKDROP) },
            ),
        )
    }
    var activeTheme by remember(screen) { mutableStateOf<CinemaTheme?>(null) }
    var themeRetry by remember(screen) { mutableIntStateOf(0) }
    val theme = activeTheme ?: CinemaTheme.Black
    var ambientRequested by remember(preferences) {
        mutableStateOf(preferences.getBoolean(VIDEO_AMBIENT_LIGHT, false))
    }
    var spatialDanmakuRequested by remember(preferences) {
        mutableStateOf(preferences.getBoolean(SPATIAL_DANMAKU, false))
    }
    var spatialDanmakuAvailable by remember(screen) { mutableStateOf<Boolean?>(null) }
    var layoutFailed by remember(screen) { mutableStateOf(false) }
    val layout = screenLayout.layout
    val projection = theme.projectionSurface
    val videoCenterX = if (projection == null) layout.placement.cinemaOffsetMeters else 0f
    val videoDistance = projection?.videoDistance ?: layout.cinemaDistanceMeters
    val size = projection?.fit(session.videoAspectRatio) ?: layout.fitCinema(session.videoAspectRatio)
    val videoWidth = size.width
    val videoHeight = size.height
    // Keep the Compose attachment raster at panel size even on the auditorium's full-size screen.
    val overlayLayoutScale = if (projection == null) {
        1f
    } else {
        minOf(1f, CINEMA_MAX_WIDTH_METERS / videoWidth, (CINEMA_MAX_WIDTH_METERS / DEFAULT_VIDEO_ASPECT) / videoHeight)
    }
    val panelWidth = converter.lengthToDp(videoWidth * overlayLayoutScale, LengthUnit.Meters)
    val panelHeight = converter.lengthToDp(videoHeight * overlayLayoutScale, LengthUnit.Meters)
    val overlayScale = Vector3(1f / overlayLayoutScale, 1f / overlayLayoutScale, 1f)
    val controlPosition = cinemaControlPosition(videoCenterX, videoHeight, videoDistance)
    val danmakuArc = remember(videoWidth, videoCenterX, videoDistance) {
        CinemaDanmakuArc(videoWidth, videoCenterX, videoDistance)
    }
    val arcPanelWidth = converter.lengthToDp(CINEMA_DANMAKU_PANEL_WIDTH, LengthUnit.Meters)
    val arcPanelHeight = converter.lengthToDp(CINEMA_DANMAKU_PANEL_HEIGHT, LengthUnit.Meters)
    val canSizeArcPanels = arcPanelWidth.value.isFinite() && arcPanelWidth.value > 0f &&
        arcPanelHeight.value.isFinite() && arcPanelHeight.value > 0f
    val useSpatialDanmaku = spatialDanmakuRequested && spatialDanmakuAvailable == true
    val useAmbient = ambientRequested && theme != CinemaTheme.Black && themeHost != null && !closing
    val ambient = rememberCinemaAmbientLight(
        enabled = useAmbient,
        canSample = session.hasRenderedOutputFrame && session.clock.ready && session.clock.playing,
        surface = screen.route.surface.takeIf { screen.ready },
        mediaKey = session.mediaGeneration,
    )
    val ambientColor = ambient.color
    LaunchedEffect(viewerAnchor, recenterRequest) {
        val anchor = viewerAnchor ?: return@LaunchedEffect
        val centered = centerCinemaOnViewer(anchor)
        recenterFailed = !centered && recenterRequest > 0
    }
    LaunchedEffect(themeHost, theme, ambientColor) {
        themeHost?.tint(ambientColor)
    }
    LaunchedEffect(themeHost, requestedTheme, themeRetry) {
        val host = themeHost ?: return@LaunchedEffect
        val next = requestedTheme
        themeFailed = !host.show(next)
        if (!themeFailed) {
            activeTheme = next
            preferences.edit { putString(THEATER_THEME, next.storedId) }
        } else if (activeTheme == null) {
            activeTheme = if (next != CinemaTheme.Matte && host.show(CinemaTheme.Matte)) {
                CinemaTheme.Matte
            } else {
                CinemaTheme.Black
            }
        }
    }
    val danmakuFrame = if (controlsVisible && screen.ready && features?.danmakuEnabled == true && features.danmaku.isNotEmpty()) {
        rememberDanmakuFrame(session, features.danmaku)
    } else {
        null
    }

    fun selectShape(curve: Boolean) {
        shapeFailed = !screen.setGeometry(videoWidth, videoHeight, curve && projection == null)
        if (!shapeFailed) {
            curved = curve
            if (preferences.getBoolean(CURVED_SCREEN, false) != curve) {
                preferences.edit().putBoolean(CURVED_SCREEN, curve).apply()
            }
        }
    }

    fun selectTheme(next: CinemaTheme) {
        if (requestedTheme == next) {
            if (themeFailed) themeRetry++
        } else {
            requestedTheme = next
        }
    }

    LaunchedEffect(screen.ready) {
        if (screen.ready && preferences.getBoolean(CURVED_SCREEN, false)) selectShape(curve = true)
    }

    fun closeCinema(beforeClose: (() -> Unit)? = null) {
        if (closing) return
        if (beforeClose == null) session.beginQaSpaceSwitch(VideoSpace.Shared)
        closing = true
        closeFailed = false
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val restoreShared = sharedMinimized
            try {
                if (restoreShared && !navigator.restoreWindowContainer(SHARED_WINDOW_ID)) {
                    session.cancelQaSpaceSwitch(VideoSpace.Shared)
                    closeFailed = true
                    return@launch
                }
                sharedMinimized = false
                // Queue the Shared Space UI before closing this attachment's composition.
                beforeClose?.invoke()
                session.expectSharedWindow()
                navigator.closeStage()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: RuntimeException) {
                if (restoreShared && !sharedMinimized) {
                    sharedMinimized = navigator.minimizeWindowContainer(SHARED_WINDOW_ID)
                }
                session.cancelQaSpaceSwitch(VideoSpace.Shared)
                Log.w(PLAYBACK_TAG, "Cinema Stage could not close (${error.javaClass.simpleName})")
                closeFailed = true
            } finally {
                closing = false
            }
        }
    }

    if (screen.ready) {
        DisposableEffect(navigator, screen) {
            // Retain the playback window. PICO can restore a minimized window while the Stage still owns navigation.
            sharedMinimized = navigator.minimizeWindowContainer(SHARED_WINDOW_ID)
            onDispose {
                if (sharedMinimized) navigator.restoreWindowContainer(SHARED_WINDOW_ID)
            }
        }
    }

    key(screen) {
        SpatialView(
            attachments = {
                if (features != null) {
                    AttachmentPanel(id = CINEMA_DANMAKU_ID) {
                        Box(modifier = Modifier.size(panelWidth, panelHeight)) {
                            if (!useSpatialDanmaku && danmakuFrame != null) {
                                DanmakuCanvas(danmakuFrame, Modifier.matchParentSize())
                            }
                        }
                    }
                    if (canSizeArcPanels) {
                        for (sector in CinemaDanmakuSector.entries) {
                            AttachmentPanel(id = sector) {
                                Box(modifier = Modifier.size(arcPanelWidth, arcPanelHeight)) {
                                    if (useSpatialDanmaku && danmakuFrame != null) {
                                        DanmakuCanvas(danmakuFrame, Modifier.matchParentSize(), sector)
                                    }
                                }
                            }
                        }
                    }
                }
                AttachmentPanel(id = CINEMA_SUBTITLES_ID) {
                    val panelSize = Modifier.size(panelWidth, panelHeight)
                    if (controlsVisible) {
                        Box(modifier = panelSize) {
                            if (screen.ready) SubtitleOverlay(session.subtitleLines, Modifier.matchParentSize())
                        }
                    } else {
                        Box(panelSize.restorePlaybackControls { controlsVisible = true })
                    }
                }
                AttachmentPanel(
                    id = CINEMA_CONTROLS_ID,
                    alignment = AttachmentPanelComponent.Alignment.TOP_CENTER,
                ) {
                    if (!controlsVisible) return@AttachmentPanel
                    val cinemaTitle = stringResource(R.string.poc_cinema)
                    Column(
                        modifier = Modifier
                            .widthIn(max = maxOf(panelWidth, converter.lengthToDp(1.15f, LengthUnit.Meters)))
                            .semantics { paneTitle = cinemaTitle }
                            .backgroundMaterial(style = Material.Regular)
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PlaybackHeading(session, screen, features)
                        PlaybackToolbar(
                            session = session,
                            screen = screen,
                            features = features,
                            screenLayout = screenLayout,
                            onChangeSource = onChangeSource?.takeUnless { closing }?.let { request -> { closeCinema(request) } },
                            inCinema = true,
                            modeEnabled = !closing,
                            onChangeMode = { closeCinema() },
                            onHideControls = { controlsVisible = false },
                            screenMounted = projection != null,
                            screenOptions = {
                                MenuItem(
                                    title = { Text(stringResource(R.string.cinema_recenter)) },
                                    onClick = {
                                        if (projection == null) screenLayout.change(layout.copy(placement = VideoPlacement.Center))
                                        recenterRequest++
                                    },
                                )
                                if (recenterFailed) Text(stringResource(R.string.cinema_recenter_failed))
                                if (projection == null && screen.ready && !closing) {
                                    MenuItem(
                                        title = {
                                            Text(stringResource(if (curved) R.string.cinema_use_flat_screen else R.string.cinema_use_curved_screen))
                                        },
                                        onClick = { selectShape(!curved) },
                                    )
                                }
                                if (features?.canShowDanmaku == true && spatialDanmakuAvailable == true && !closing) {
                                    MenuItem(
                                        title = {
                                            Text(
                                                stringResource(
                                                    if (useSpatialDanmaku) R.string.cinema_use_screen_danmaku
                                                    else R.string.cinema_use_spatial_danmaku,
                                                ),
                                            )
                                        },
                                        onClick = {
                                            spatialDanmakuRequested = !spatialDanmakuRequested
                                            preferences.edit { putBoolean(SPATIAL_DANMAKU, spatialDanmakuRequested) }
                                        },
                                    )
                                }
                            },
                            environmentOptions = {
                                CinemaThemeOptions(theme, enabled = themeHost != null && !closing, onSelect = ::selectTheme)
                                if (theme != CinemaTheme.Black && !closing) {
                                    MenuItem(
                                        title = {
                                            Text(
                                                stringResource(
                                                    if (ambientRequested) R.string.cinema_disable_ambient_light
                                                    else R.string.cinema_enable_ambient_light,
                                                ),
                                            )
                                        },
                                        onClick = {
                                            ambientRequested = !ambientRequested
                                            preferences.edit { putBoolean(VIDEO_AMBIENT_LIGHT, ambientRequested) }
                                        },
                                    )
                                }
                            },
                        )
                        if (features?.canShowDanmaku == true && spatialDanmakuAvailable == false) {
                            Text(stringResource(R.string.cinema_spatial_danmaku_unavailable))
                        }
                        if (useAmbient && ambient.unavailable) {
                            Text(stringResource(R.string.cinema_ambient_light_unavailable))
                        }
                        if (themeFailed) Text(stringResource(R.string.cinema_theme_unavailable))
                        if (projection == null && shapeFailed) Text(stringResource(R.string.cinema_screen_shape_failed))
                        if (layoutFailed) Text(stringResource(R.string.screen_layout_failed))
                        if (closeFailed) Text(stringResource(R.string.poc_cinema_close_failed))
                    }
                }
            },
            initial = { content, attachments ->
                val anchor = Entity().apply {
                    components.set(TransformComponent().apply { setPosition(Vector3(0f, 1.5f, 0f)) })
                }
                content.addEntity(anchor)
                screen.create(session, videoWidth, videoHeight)?.let { video ->
                    video.components.set(TransformComponent().apply {
                        setPosition(Vector3(videoCenterX, 0f, -videoDistance))
                    })
                    anchor.addChild(video)
                    themeHost = CinemaThemeHost(anchor)
                    if (features != null) {
                        attachments.entity(CINEMA_DANMAKU_ID)?.let { overlay ->
                            screen.addCinemaOverlay(overlay, spacing = 0.01f)
                            overlay.components[TransformComponent::class.java]?.setScaleVector(overlayScale)
                        }
                        spatialDanmakuAvailable = canSizeArcPanels && danmakuArc.attach(video, attachments)
                    }
                    attachments.entity(CINEMA_SUBTITLES_ID)?.let { overlay ->
                        screen.addCinemaOverlay(overlay, spacing = 0.02f)
                        overlay.components[TransformComponent::class.java]?.setScaleVector(overlayScale)
                    }
                }
                attachments.entity(CINEMA_CONTROLS_ID)?.let { controls ->
                    controls.components[TransformComponent::class.java]?.apply {
                        setPosition(controlPosition)
                        setScaleVector(Vector3(CINEMA_CONTROLS_SCALE, CINEMA_CONTROLS_SCALE, 1f))
                    }
                    anchor.addChild(controls)
                }
                viewerAnchor = anchor
            },
            update = { _, attachments ->
                if (screen.ready) {
                    layoutFailed = !screen.setGeometry(videoWidth, videoHeight, curved && projection == null)
                    screen.positionCinema(videoCenterX, videoDistance)
                    attachments.entity(CINEMA_DANMAKU_ID)?.components?.get(TransformComponent::class.java)
                        ?.setScaleVector(overlayScale)
                    attachments.entity(CINEMA_SUBTITLES_ID)?.components?.get(TransformComponent::class.java)
                        ?.setScaleVector(overlayScale)
                    if (spatialDanmakuAvailable == true) {
                        spatialDanmakuAvailable = danmakuArc.positionPanels(attachments)
                    }
                }
                attachments.entity(CINEMA_CONTROLS_ID)?.components?.get(TransformComponent::class.java)?.setPosition(
                    controlPosition,
                )
            },
        )
    }
}

private val playbackBarWidth = 720.dp

@Composable
private fun Modifier.restorePlaybackControls(onClick: () -> Unit): Modifier {
    val label = stringResource(R.string.player_show_controls)
    return this
        .clickable(interactionSource = null, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick)
        .semantics { contentDescription = label }
}

@Composable
private fun PlaybackHeading(
    session: PlaybackSession,
    screen: VideoScreen,
    features: PlaybackFeatures?,
    maxWidth: Dp = playbackBarWidth,
    onOpenCatalog: (() -> Unit)? = null,
) {
    val episodeMessage = features?.episodeChangeMessage ?: 0
    val status = when {
        session.isRuleMedia && episodeMessage != 0 && features?.episodePickerOpen != true -> episodeMessage
        screen.surfaceFailed -> R.string.poc_surface_failed
        session.status in listOf(R.string.stream_ready, R.string.poc_ready, R.string.poc_waiting_play) -> 0
        else -> session.status
    }
    val title = if (session.isRuleMedia) {
        session.watchTitle ?: stringResource(R.string.stream_title)
    } else {
        stringResource(session.sample.title)
    }
    Row(
        modifier = Modifier.widthIn(max = maxWidth).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onOpenCatalog != null) {
            PlayerIconButton(PicoIcons.Outlined.ArrowLeft, R.string.catalog_title, onClick = onOpenCatalog)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = PicoTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (status != 0) {
                Text(
                    stringResource(status),
                    color = PicoTheme.colorScheme.labelSecondary,
                    style = PicoTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PlaybackToolbar(
    session: PlaybackSession,
    screen: VideoScreen,
    features: PlaybackFeatures?,
    screenLayout: VideoScreenLayoutState,
    modeEnabled: Boolean,
    onChangeMode: () -> Unit,
    onHideControls: () -> Unit,
    screenMounted: Boolean = false,
    onChangeSource: (() -> Unit)? = null,
    contentWidth: Dp = playbackBarWidth,
    inCinema: Boolean = false,
    modeOpening: Boolean = false,
    screenOptions: @Composable () -> Unit = {},
    environmentOptions: @Composable (() -> Unit)? = null,
) {
    val hitSize = if (inCinema) 56.dp else 44.dp
    val episodeFeatures = features?.takeIf { session.isRuleMedia && it.playableEpisodes.isNotEmpty() }
    val canSeek = screen.ready && session.canSeek
    Column(
        modifier = Modifier.widthIn(max = contentWidth).fillMaxWidth()
            .background(PicoTheme.colorScheme.fillTertiary, RoundedCornerShape(14.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PlaybackTimeline(session, screen.ready)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val hasSeekButtons = session.isRuleMedia && maxWidth >= if (inCinema) 630.dp else 480.dp
            val hasRoomForGroups = maxWidth >= if (inCinema) 540.dp else 385.dp
            Row(
                modifier = if (hasRoomForGroups) Modifier.fillMaxWidth()
                    else Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(if (inCinema) 6.dp else 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerIconButton(
                    if (session.playRequested) PicoIcons.Outlined.PlayerPause else PicoIcons.Outlined.PlayerPlay,
                    if (session.playRequested) R.string.poc_pause else R.string.poc_play,
                    enabled = screen.ready,
                    primary = true,
                    hitSize = hitSize,
                    onClick = session::togglePlayback,
                )
                if (hasSeekButtons) {
                    PlayerIconButton(
                        PicoIcons.Outlined.ArrowLongLeft, R.string.stream_rewind, canSeek,
                        counter = "10", hitSize = hitSize, onClick = session::seekBack,
                    )
                    PlayerIconButton(
                        PicoIcons.Outlined.ArrowLongRight, R.string.stream_forward, canSeek,
                        counter = "10", hitSize = hitSize, onClick = session::seekForward,
                    )
                }
                val stereoAction = stringResource(
                    if (session.stereoEnabled) R.string.cinema_stereo_disable else R.string.cinema_stereo_enable,
                )
                val stereoTint = when {
                    !screen.ready -> PicoTheme.colorScheme.labelPrimary.copy(alpha = 0.38f)
                    session.stereoEnabled -> PicoTheme.colorScheme.interaction
                    else -> PicoTheme.colorScheme.labelPrimary
                }
                Box(
                    modifier = Modifier.heightIn(min = hitSize)
                        .semantics { contentDescription = stereoAction }
                        .toggleable(
                            value = session.stereoEnabled,
                            interactionSource = null,
                            indication = null,
                            enabled = screen.ready,
                            role = Role.Switch,
                            onValueChange = session::changeStereoEnabled,
                        )
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.stereo_toggle_label), color = stereoTint, maxLines = 1)
                }
                if (hasRoomForGroups) Spacer(Modifier.weight(1f))
                if (episodeFeatures != null) PlaybackEpisodePicker(episodeFeatures, hitSize)
                if (features?.canShowDanmaku == true) DanmakuMatchControls(features, hitSize = hitSize)
                PlaybackSettingsMenu(
                    session = session,
                    screenLayout = screenLayout,
                    outputReady = screen.ready,
                    screenMounted = screenMounted,
                    onChangeSource = onChangeSource?.takeUnless { episodeFeatures?.changingEpisode == true },
                    onChangeDanmakuSource = features?.let {
                        if (it.canChangeDanmakuMatch && it.danmakuMatch == null) it::openDanmakuMatch else null
                    },
                    screenOptions = screenOptions,
                    environmentOptions = environmentOptions,
                    playbackExtras = when {
                        !session.isRuleMedia -> {
                            {
                                if (canSeek) {
                                    MenuItem(
                                        title = { Text(stringResource(R.string.poc_seek)) },
                                        onClick = session::seekToPreview,
                                    )
                                }
                                MenuItem(
                                    title = {
                                        val label = if (session.sample == VideoSample.M01) R.string.poc_use_hls else R.string.poc_use_mp4
                                        Text(stringResource(label))
                                    },
                                    onClick = session::switchSample,
                                )
                            }
                        }
                        !hasSeekButtons && canSeek -> {
                            {
                                MenuItem(title = { Text(stringResource(R.string.stream_rewind)) }, onClick = session::seekBack)
                                MenuItem(title = { Text(stringResource(R.string.stream_forward)) }, onClick = session::seekForward)
                            }
                        }
                        else -> null
                    },
                ) { open, openScreen ->
                    Row(horizontalArrangement = Arrangement.spacedBy(if (inCinema) 6.dp else 3.dp)) {
                        if (inCinema) {
                            PlayerIconButton(
                                PicoIcons.Outlined.Crop,
                                R.string.screen_layout,
                                hitSize = hitSize,
                                onClick = openScreen,
                            )
                        }
                        PlayerIconButton(
                            PicoIcons.Outlined.Ellipsis,
                            R.string.player_playback_options,
                            hitSize = hitSize,
                            onClick = open,
                        )
                    }
                }
                PlayerIconButton(
                    PicoIcons.Outlined.EyeSlash,
                    R.string.player_hide_controls,
                    enabled = modeEnabled,
                    hitSize = hitSize,
                    onClick = onHideControls,
                )
                PlayerIconButton(
                    if (inCinema) PicoIcons.Outlined.Collapse else PicoIcons.Outlined.Expand,
                    when {
                        inCinema -> R.string.poc_leave_cinema
                        modeOpening -> R.string.poc_cinema_opening
                        else -> R.string.poc_enter_cinema
                    },
                    enabled = modeEnabled,
                    hitSize = hitSize,
                    onClick = onChangeMode,
                )
            }
        }
        val stereoMessage = when (session.stereoState) {
            StereoPlaybackState.WarmingUp -> R.string.cinema_stereo_warming
            StereoPlaybackState.Unsupported -> R.string.cinema_stereo_format
            StereoPlaybackState.Failed -> R.string.cinema_stereo_fallback
            else -> 0
        }
        if (stereoMessage != 0) {
            Text(stringResource(stereoMessage), style = PicoTheme.typography.bodySmall)
        }
        val commentMessage = features?.danmakuMessage ?: 0
        if (commentMessage != 0) {
            Text(
                stringResource(commentMessage),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                style = PicoTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun rememberVideoScreen(session: PlaybackSession, space: VideoSpace): VideoScreen {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val screen = remember(session, space, lifecycle) { VideoScreen(space) }
    DisposableEffect(session, screen, lifecycle) {
        session.attach(context, screen.route)
        val observer = LifecycleEventObserver { owner, _ ->
            screen.route.visible = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            session.updateOutput()
        }
        lifecycle.addObserver(observer)
        screen.route.visible = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        session.updateOutput()
        onDispose {
            lifecycle.removeObserver(observer)
            session.detach(screen.route, screen::release)
        }
    }
    return screen
}

private class VideoScreen(space: VideoSpace) {
    private data class Geometry(val width: Float, val height: Float, val curved: Boolean)

    val route = VideoOutputRoute<Surface>(space)
    var surfaceFailed by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    private var texture: SurfaceRenderTexture? = null
    private var entity: Entity? = null
    private var videoComponent: VideoComponent? = null
    private var videoMesh: MeshResource? = null
    private var geometry: Geometry? = null
    private var failedGeometry: Geometry? = null
    private var cinemaPosition: Pair<Float, Float>? = null
    private var cinemaDepth = 0f
    private val cinemaOverlays = mutableListOf<Pair<TransformComponent, Float>>()

    fun create(session: PlaybackSession, width: Float, height: Float): Entity? {
        entity?.let { return it }
        val outputTexture = SurfaceRenderTexture()
        val surface = outputTexture.acquireSurface()
        if (surface == null) {
            outputTexture.close()
            surfaceFailed = true
            Log.e(PLAYBACK_TAG, "${route.space} could not acquire a video surface")
            return null
        }

        outputTexture.toGlobal()
        texture = outputTexture
        val material = VideoMaterial(
            BlendingMode.OPAQUE, VideoDimensionMode.MONO, MaterialCullingMode.BACK,
        )
        material.bindSurfaceRenderTexture(outputTexture)
        val mesh = createFlatMesh(width, height)
        if (mesh == null) {
            surface.release()
            outputTexture.close()
            texture = null
            surfaceFailed = true
            Log.e(PLAYBACK_TAG, "${route.space} could not create a video mesh")
            return null
        }
        val component = VideoComponent(mesh, material)
        val panel = Entity().apply { components.set(component) }
        videoComponent = component
        videoMesh = mesh
        geometry = Geometry(width, height, curved = false)
        entity = panel
        route.surface = surface
        route.setStereoLayout = { stereo ->
            material.setDimensionMode(if (stereo) VideoDimensionMode.SIDE_BY_SIDE else VideoDimensionMode.MONO)
        }
        session.updateOutput()
        ready = true
        return panel
    }

    fun setGeometry(width: Float, height: Float, curved: Boolean): Boolean {
        val video = videoComponent ?: return false
        val next = Geometry(width, height, curved)
        if (next == geometry) return true
        if (width <= 0f || height <= 0f || !width.isFinite() || !height.isFinite()) return false
        if (next == failedGeometry) return false
        failedGeometry = next

        return try {
            val curve = if (curved) createCinemaCurveMesh(width, height) ?: return false else null
            val mesh = curve?.mesh ?: createFlatMesh(width, height) ?: return false
            try {
                video.setMesh(mesh)
            } catch (error: Exception) {
                mesh.close()
                throw error
            }
            val previous = videoMesh
            videoMesh = mesh
            geometry = next
            failedGeometry = null
            previous?.close()
            cinemaDepth = curve?.frontDepth ?: 0f
            // Keep planar overlays just ahead of even the closest point on the curve.
            cinemaOverlays.forEach { (transform, spacing) ->
                transform.setPosition(Vector3(0f, 0f, cinemaDepth + spacing))
            }
            true
        } catch (error: Exception) {
            Log.w(PLAYBACK_TAG, "${route.space} mesh update failed (${error.javaClass.simpleName})")
            false
        }
    }

    fun positionCinema(x: Float, distance: Float) {
        val position = x to distance
        if (cinemaPosition == position) return
        val transform = entity?.components?.get(TransformComponent::class.java) ?: return
        transform.setPosition(Vector3(x, 0f, -distance))
        cinemaPosition = position
    }

    fun addCinemaOverlay(overlay: Entity, spacing: Float) {
        overlay.components[TransformComponent::class.java]?.let { transform ->
            transform.setPosition(Vector3(0f, 0f, cinemaDepth + spacing))
            cinemaOverlays.add(transform to spacing)
        }
        entity?.addChild(overlay)
    }

    fun release() {
        route.setStereoLayout = null
        entity?.destroy()
        videoMesh?.close()
        route.surface?.release()
        texture?.close()
    }

    private fun createFlatMesh(width: Float, height: Float): MeshResource? {
        val mesh = MeshResource.createVideoPanel(width, height, 0f)
        if (!mesh.valid) {
            mesh.close()
            return null
        }
        mesh.toGlobal()
        return mesh
    }
}
