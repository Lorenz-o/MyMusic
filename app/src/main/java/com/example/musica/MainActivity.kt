package com.mymusic
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
class MainActivity : ComponentActivity() {
 override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState)
  setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Column(Modifier.padding(24.dp)) {
   Text("MyMusic", style=MaterialTheme.typography.headlineMedium)
   Text("Fondamenta iniziali: libreria locale, database e player.")
   Text("Prossimo passo: permesso audio, scansione e controlli di riproduzione.")
  } } } }
}
