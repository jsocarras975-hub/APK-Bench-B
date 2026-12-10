// Copyright (C) 2026 N3xUs Konc3ptz
// SPDX-License-Identifier: GPL-3.0-or-later WITH Classpath-exception-2.0
package dev.ide.android.support.templates

import dev.ide.android.support.AndroidFeatureDependencies
import dev.ide.android.support.BuildFeatures
import dev.ide.model.template.ProjectScaffold
import dev.ide.model.template.ProjectTemplate
import dev.ide.model.template.TemplateArgs
import dev.ide.model.template.TemplateCategory
import dev.ide.model.template.TemplateDependency
import dev.ide.model.template.TemplateId
import dev.ide.model.template.TemplateParameter

/**
 * Bench-B starters (Phase 7): three more templates in the Phase 3 pattern — the same
 * [JuanAppTemplateSupport.baseApp] scaffold, the same SDK pickers, a real working feature skeleton,
 * no placeholder code. The Compose ones enable the Compose build feature, like
 * [JetpackComposeAppTemplate]; the Hilt + Room one relies on the IDE's bundled KSP processors, so it
 * only declares the runtimes.
 */
object ComposeHiltRoomAppTemplate : ProjectTemplate {
    override val id = TemplateId("android-compose-hilt-room")
    override val displayName = "Compose + Hilt + Room"
    override val description = "A notes app in the shape of AegisCall: Compose UI, Hilt injection, Room database — add a note, see it saved, tap to delete."
    override val category = TemplateCategory.ANDROID
    override val iconId = "module.android"

    override fun parameters(): List<TemplateParameter> = listOf(
        AndroidTemplateSupport.minSdkParamFrom(AndroidFeatureDependencies.COMPOSE_MIN_SDK),
        AndroidTemplateSupport.targetSdkParam,
    )

    override fun dependencies(args: TemplateArgs): List<TemplateDependency> =
        (AndroidFeatureDependencies.COMPOSE + AndroidFeatureDependencies.HILT + AndroidFeatureDependencies.ROOM)
            .map { TemplateDependency("app", it) }

    override fun generate(scaffold: ProjectScaffold, args: TemplateArgs) {
        val pkg = args.packageName
        JuanAppTemplateSupport.baseApp(
            scaffold, args,
            JuanAppTemplateSupport.minSdk(args), JuanAppTemplateSupport.targetSdk(args),
            primaryColor = "#FF0F766E",
            stringsXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <string name="app_name">${args.name}</string>
                <string name="add_hint">A note…</string>
                <string name="add_button">Add</string>
                <string name="empty">No notes yet — add one above.</string>
                <string name="delete">Delete</string>
            </resources>
            """,
            buildFeatures = BuildFeatures(compose = true),
            applicationName = "App",
        )
        val path = AndroidTemplateSupport.pkgPath(pkg)
        scaffold.writeText(
            "app/src/main/kotlin/$path/App.kt",
            """
            package $pkg

            import android.app.Application
            import dagger.hilt.android.HiltAndroidApp

            /** The Hilt entry point for the whole app: every @AndroidEntryPoint below gets its dependencies from here. */
            @HiltAndroidApp
            class App : Application()
            """,
        )
        scaffold.writeText(
            "app/src/main/kotlin/$path/data/Note.kt",
            """
            package $pkg.data

            import androidx.room.Entity
            import androidx.room.PrimaryKey

            /** One saved note: its text, and the id Room hands it when it is inserted. */
            @Entity(tableName = "notes")
            data class Note(
                @PrimaryKey(autoGenerate = true) val id: Int = 0,
                val text: String,
            )
            """,
        )
        scaffold.writeText(
            "app/src/main/kotlin/$path/data/NoteDao.kt",
            """
            package $pkg.data

            import androidx.room.Dao
            import androidx.room.Delete
            import androidx.room.Insert
            import androidx.room.Query
            import kotlinx.coroutines.flow.Flow

            /** How the app reads and writes notes: newest first, as a Flow the UI collects. */
            @Dao
            interface NoteDao {
                @Query("SELECT * FROM notes ORDER BY id DESC")
                fun all(): Flow<List<Note>>

                @Insert
                suspend fun insert(note: Note)

                @Delete
                suspend fun delete(note: Note)
            }
            """,
        )
        scaffold.writeText(
            "app/src/main/kotlin/$path/data/AppDatabase.kt",
            """
            package $pkg.data

            import androidx.room.Database
            import androidx.room.RoomDatabase

            /** The local database: one table, one DAO. Room generates the implementation at build time. */
            @Database(entities = [Note::class], version = 1, exportSchema = false)
            abstract class AppDatabase : RoomDatabase() {
                abstract fun notes(): NoteDao
            }
            """,
        )
        scaffold.writeText(
            "app/src/main/kotlin/$path/di/AppModule.kt",
            """
            package $pkg.di

            import android.content.Context
            import androidx.room.Room
            import dagger.Module
            import dagger.Provides
            import dagger.hilt.InstallIn
            import dagger.hilt.android.qualifiers.ApplicationContext
            import dagger.hilt.components.SingletonComponent
            import $pkg.data.AppDatabase
            import $pkg.data.NoteDao
            import javax.inject.Singleton

            /** What Hilt provides, and how: one database for the whole app, and its DAO. */
            @Module
            @InstallIn(SingletonComponent::class)
            object AppModule {
                @Provides
                @Singleton
                fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
                    Room.databaseBuilder(context, AppDatabase::class.java, "notes.db").build()

                @Provides
                fun provideDao(database: AppDatabase): NoteDao = database.notes()
            }
            """,
        )
        scaffold.writeText(
            "app/src/main/kotlin/$path/NotesViewModel.kt",
            """
            package $pkg

            import androidx.lifecycle.ViewModel
            import androidx.lifecycle.viewModelScope
            import dagger.hilt.android.lifecycle.HiltViewModel
            import $pkg.data.Note
            import $pkg.data.NoteDao
            import kotlinx.coroutines.flow.SharingStarted
            import kotlinx.coroutines.flow.StateFlow
            import kotlinx.coroutines.flow.stateIn
            import kotlinx.coroutines.launch
            import javax.inject.Inject

            /** The notes screen's state: the saved notes, and adding/deleting them through the DAO. */
            @HiltViewModel
            class NotesViewModel @Inject constructor(
                private val dao: NoteDao,
            ) : ViewModel() {
                val notes: StateFlow<List<Note>> = dao.all()
                    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

                fun add(text: String) {
                    if (text.isBlank()) return
                    viewModelScope.launch { dao.insert(Note(text = text.trim())) }
                }

                fun delete(note: Note) {
                    viewModelScope.launch { dao.delete(note) }
                }
            }
            """,
        )
        scaffold.writeText(
            "app/src/main/kotlin/$path/MainActivity.kt",
            """
            package $pkg

            import android.os.Bundle
            import androidx.activity.ComponentActivity
            import androidx.activity.compose.setContent
            import androidx.compose.foundation.layout.Column
            import androidx.compose.foundation.layout.Row
            import androidx.compose.foundation.layout.fillMaxWidth
            import androidx.compose.foundation.layout.padding
            import androidx.compose.foundation.lazy.LazyColumn
            import androidx.compose.foundation.lazy.items
            import androidx.compose.material3.Button
            import androidx.compose.material3.Text
            import androidx.compose.material3.TextButton
            import androidx.compose.material3.TextField
            import androidx.compose.runtime.Composable
            import androidx.compose.runtime.collectAsState
            import androidx.compose.runtime.getValue
            import androidx.compose.runtime.mutableStateOf
            import androidx.compose.runtime.remember
            import androidx.compose.runtime.setValue
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.unit.dp
            import androidx.lifecycle.ViewModelProvider
            import dagger.hilt.android.AndroidEntryPoint

            /**
             * A notes app: type a note, add it, and it is saved in Room; tap Delete to remove it again.
             * The ViewModel comes from Hilt, so the activity never builds the database by hand.
             */
            @AndroidEntryPoint
            class MainActivity : ComponentActivity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    val viewModel = ViewModelProvider(this)[NotesViewModel::class.java]
                    setContent { NotesScreen(viewModel) }
                }
            }

            @Composable
            private fun NotesScreen(viewModel: NotesViewModel) {
                val notes by viewModel.notes.collectAsState()
                var draft by remember { mutableStateOf("") }
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        TextField(
                            value = draft,
                            onValueChange = { draft = it },
                            placeholder = { Text("A note…") },
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { viewModel.add(draft); draft = "" },
                            modifier = Modifier.padding(start = 8.dp),
                        ) { Text("Add") }
                    }
                    if (notes.isEmpty()) {
                        Text("No notes yet — add one above.", Modifier.padding(top = 16.dp))
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            items(notes, key = { it.id }) { note ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Text(note.text, Modifier.weight(1f))
                                    TextButton(onClick = { viewModel.delete(note) }) { Text("Delete") }
                                }
                            }
                        }
                    }
                }
            }
            """,
        )
    }
}

/**
 * Tap the Target: a 30-second reaction game in Compose. A circle appears at a random spot; tap it to
 * score a point and it jumps somewhere else. When the time runs out the score stays on screen with
 * the best score of the session, and Play again starts a fresh round.
 */
object SimpleGameAppTemplate : ProjectTemplate {
    override val id = TemplateId("android-simple-game")
    override val displayName = "Simple Game"
    override val description = "Tap the Target: a 30-second reaction game in Compose — tap the circle when it appears, beat your best score."
    override val category = TemplateCategory.ANDROID
    override val iconId = "module.android"

    override fun parameters(): List<TemplateParameter> = listOf(
        AndroidTemplateSupport.minSdkParamFrom(AndroidFeatureDependencies.COMPOSE_MIN_SDK),
        AndroidTemplateSupport.targetSdkParam,
    )

    override fun dependencies(args: TemplateArgs): List<TemplateDependency> =
        AndroidFeatureDependencies.COMPOSE.map { TemplateDependency("app", it) }

    override fun generate(scaffold: ProjectScaffold, args: TemplateArgs) {
        val pkg = args.packageName
        JuanAppTemplateSupport.baseApp(
            scaffold, args,
            JuanAppTemplateSupport.minSdk(args), JuanAppTemplateSupport.targetSdk(args),
            primaryColor = "#FFFF8F00",
            stringsXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <string name="app_name">${args.name}</string>
                <string name="tap_target">Tap the circle!</string>
                <string name="time_up">Time’s up!</string>
                <string name="play_again">Play again</string>
            </resources>
            """,
            buildFeatures = BuildFeatures(compose = true),
        )
        val path = AndroidTemplateSupport.pkgPath(pkg)
        scaffold.writeText(
            "app/src/main/kotlin/$path/MainActivity.kt",
            """
            package $pkg

            import android.os.Bundle
            import androidx.activity.ComponentActivity
            import androidx.activity.compose.setContent
            import androidx.compose.foundation.background
            import androidx.compose.foundation.clickable
            import androidx.compose.foundation.layout.Box
            import androidx.compose.foundation.layout.Column
            import androidx.compose.foundation.layout.fillMaxSize
            import androidx.compose.foundation.layout.offset
            import androidx.compose.foundation.layout.padding
            import androidx.compose.foundation.layout.size
            import androidx.compose.foundation.shape.CircleShape
            import androidx.compose.material3.Button
            import androidx.compose.material3.Text
            import androidx.compose.runtime.Composable
            import androidx.compose.runtime.LaunchedEffect
            import androidx.compose.runtime.getValue
            import androidx.compose.runtime.mutableStateOf
            import androidx.compose.runtime.remember
            import androidx.compose.runtime.setValue
            import androidx.compose.ui.Alignment
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.draw.clip
            import androidx.compose.ui.graphics.Color
            import androidx.compose.ui.unit.dp
            import kotlinx.coroutines.delay
            import kotlin.random.Random

            /** How long a round lasts, in seconds. */
            private const val ROUND_SECONDS = 30

            /**
             * Tap the Target: a circle appears at a random spot, tap it to score and it jumps somewhere
             * else. Thirty seconds a round; the best score of the session stays on screen.
             */
            class MainActivity : ComponentActivity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    setContent { GameScreen() }
                }
            }

            @Composable
            private fun GameScreen() {
                var score by remember { mutableStateOf(0) }
                var best by remember { mutableStateOf(0) }
                var secondsLeft by remember { mutableStateOf(ROUND_SECONDS) }
                var playing by remember { mutableStateOf(true) }
                var targetX by remember { mutableStateOf(0.5f) }
                var targetY by remember { mutableStateOf(0.5f) }

                if (playing && secondsLeft > 0) {
                    LaunchedEffect(secondsLeft) {
                        delay(1000)
                        secondsLeft -= 1
                        if (secondsLeft == 0) {
                            playing = false
                            if (score > best) best = score
                        }
                    }
                }

                Column(
                    Modifier.fillMaxSize().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Score: " + score + "   Best: " + best)
                    Text("Time: " + secondsLeft + "s")
                    if (playing) {
                        Text("Tap the circle!", Modifier.padding(top = 8.dp))
                        Box(Modifier.fillMaxSize()) {
                            Box(
                                Modifier
                                    .offset((targetX * 260).dp, (targetY * 380).dp)
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFFF8F00))
                                    .clickable {
                                        score += 1
                                        targetX = Random.nextFloat()
                                        targetY = Random.nextFloat()
                                    },
                            )
                        }
                    } else {
                        Text("Time’s up! You scored " + score + ".", Modifier.padding(top = 24.dp))
                        Button(
                            onClick = {
                                score = 0
                                secondsLeft = ROUND_SECONDS
                                playing = true
                            },
                            modifier = Modifier.padding(top = 16.dp),
                        ) { Text("Play again") }
                    }
                }
            }
            """,
        )
    }
}

/**
 * The N3xUs starter: the studio's home screen — N3xUs Konc3pt'z in navy and cyan, the services with
 * their final catalog prices, and the links that reach the studio (site, email). A starting point for
 * a business app, not a demo: change the services and the app is yours.
 */
object N3xUsStarterAppTemplate : ProjectTemplate {
    override val id = TemplateId("android-n3xus-starter")
    override val displayName = "N3xUs Starter"
    override val description = "The studio starter: N3xUs Konc3pt’z branding (navy + cyan), services with prices, and contact links — a home screen for a business app."
    override val category = TemplateCategory.ANDROID
    override val iconId = "module.android"

    override fun parameters(): List<TemplateParameter> = listOf(
        AndroidTemplateSupport.minSdkParamFrom(AndroidFeatureDependencies.COMPOSE_MIN_SDK),
        AndroidTemplateSupport.targetSdkParam,
    )

    override fun dependencies(args: TemplateArgs): List<TemplateDependency> =
        AndroidFeatureDependencies.COMPOSE.map { TemplateDependency("app", it) }

    override fun generate(scaffold: ProjectScaffold, args: TemplateArgs) {
        val pkg = args.packageName
        JuanAppTemplateSupport.baseApp(
            scaffold, args,
            JuanAppTemplateSupport.minSdk(args), JuanAppTemplateSupport.targetSdk(args),
            primaryColor = "#FF0A1931",
            stringsXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <string name="app_name">${args.name}</string>
                <string name="studio_tagline">Web design, development &amp; hosting — South Texas</string>
                <string name="visit_site">Visit N3xUsKonc3ptz.com</string>
                <string name="email_studio">Email the studio</string>
            </resources>
            """,
            buildFeatures = BuildFeatures(compose = true),
        )
        val path = AndroidTemplateSupport.pkgPath(pkg)
        scaffold.writeText(
            "app/src/main/kotlin/$path/MainActivity.kt",
            """
            package $pkg

            import android.content.Intent
            import android.net.Uri
            import android.os.Bundle
            import androidx.activity.ComponentActivity
            import androidx.activity.compose.setContent
            import androidx.compose.foundation.background
            import androidx.compose.foundation.layout.Column
            import androidx.compose.foundation.layout.fillMaxSize
            import androidx.compose.foundation.layout.fillMaxWidth
            import androidx.compose.foundation.layout.padding
            import androidx.compose.material3.Button
            import androidx.compose.material3.ButtonDefaults
            import androidx.compose.material3.Text
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.Alignment
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.graphics.Color
            import androidx.compose.ui.platform.LocalContext
            import androidx.compose.ui.text.font.FontWeight
            import androidx.compose.ui.unit.dp
            import androidx.compose.ui.unit.sp

            /** The studio colors: navy and cyan, the same pair the studio site and emails use. */
            private val Navy = Color(0xFF0A1931)
            private val Cyan = Color(0xFF00E5FF)

            /** The services, with the final catalog prices — change them here and the screen follows. */
            private val SERVICES = listOf(
                "Web Design — \$375",
                "Landing Page — \$150",
                "Web Development — \$675",
                "Android App — \$300",
                "Cloud Hosting — \$19.99/mo",
            )

            /**
             * The N3xUs home screen: the studio name and tagline, the services with their prices, and
             * two buttons that reach the studio — the site and an email.
             */
            class MainActivity : ComponentActivity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    setContent { N3xUsScreen() }
                }
            }

            @Composable
            private fun N3xUsScreen() {
                val context = LocalContext.current
                Column(
                    Modifier.fillMaxSize().background(Navy).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "N3xUs Konc3pt'z",
                        color = Cyan,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 32.dp),
                    )
                    Text(
                        "Web design, development & hosting — South Texas",
                        color = Color.White,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    for (service in SERVICES) {
                        Text(service, color = Color.White, modifier = Modifier.padding(top = 16.dp))
                    }
                    Button(
                        onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://N3xUsKonc3ptz.com")))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Navy),
                        modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                    ) { Text("Visit N3xUsKonc3ptz.com") }
                    Button(
                        onClick = {
                            context.startActivity(
                                Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:j.socarras@n3xuskonc3ptz.com")),
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Navy),
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    ) { Text("Email the studio") }
                }
            }
            """,
        )
    }
}
