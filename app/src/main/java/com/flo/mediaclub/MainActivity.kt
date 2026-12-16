package com.flo.mediaclub

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.flo.mediaclub.ui.theme.MediaClubTheme
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MediaClubTheme {
                MediaClub()
            }
        }
    }
}

@Composable
fun MediaClub(modifier: Modifier = Modifier) {
    Scaffold(
        topBar = { AppTopBar() },
        bottomBar = { AppBottomBar() },
        floatingActionButton = { AppFloatingButton() },
        modifier = modifier
    ) { innerPadding ->
        HomeBody(Modifier.padding(innerPadding))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTopBar(modifier: Modifier = Modifier) {
    TopAppBar(
        title = {
            Text("Media Club")
        }
    )
}

@Composable
fun AppBottomBar(modifier: Modifier = Modifier) {

}

@Composable
fun AppFloatingButton(modifier: Modifier = Modifier) {
    FloatingActionButton( onClick = {  } ) {
        Icon(imageVector = ImageVector.vectorResource(id=R.drawable.account), "Account")
    }
}


@Composable
fun HomeBody(modifier: Modifier = Modifier) {

}

@Preview(showBackground = true)
@Composable
fun Preview() {
    MediaClubTheme {
        MediaClub()
    }
}