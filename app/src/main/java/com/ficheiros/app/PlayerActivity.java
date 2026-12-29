package com.ficheiros.app;
import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import java.io.File;

/** Leitor de vídeo do próprio Android (ExoPlayer), em ecrã inteiro. */
public class PlayerActivity extends Activity {
  ExoPlayer player;PlayerView view;long position;boolean playing=true;String path;

  protected void onCreate(Bundle b){
    super.onCreate(b);
    path=getIntent().getStringExtra("path");
    if(path==null){finish();return;}
    if(b!=null){position=b.getLong("position");playing=b.getBoolean("playing");}
    view=new PlayerView(this);
    view.setKeepScreenOn(true);
    setContentView(view);
  }
  protected void onStart(){
    super.onStart();
    if(path==null)return;
    player=new ExoPlayer.Builder(this).build();
    player.addListener(new Player.Listener(){
      public void onPlayerError(PlaybackException e){fail();}
    });
    view.setPlayer(player);
    player.setMediaItem(MediaItem.fromUri(Uri.fromFile(new File(path))));
    player.seekTo(position);
    player.setPlayWhenReady(playing);
    player.prepare();
  }
  /* se o telemóvel não conseguir ler o formato, oferece outra aplicação */
  void fail(){
    Toast.makeText(this,"Este telemóvel não consegue ler este vídeo aqui.",Toast.LENGTH_LONG).show();
    MainActivity.openWith(this,path);
    finish();
  }
  protected void onStop(){
    if(player!=null){
      position=player.getCurrentPosition();playing=player.getPlayWhenReady();
      player.release();player=null;
    }
    super.onStop();
  }
  protected void onSaveInstanceState(Bundle b){
    super.onSaveInstanceState(b);
    b.putLong("position",player!=null?player.getCurrentPosition():position);
    b.putBoolean("playing",player!=null?player.getPlayWhenReady():playing);
  }
}
