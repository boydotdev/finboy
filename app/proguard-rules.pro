# kotlinx.serialization's bundled consumer rules retain generated serializers.
-keepattributes Signature,InnerClasses,EnclosingMethod

# WorkManager restores queued downloads by worker class name.
-keep class dev.boy.finboy.downloads.engine.DownloadWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# WorkManager restores queued playback sync by worker class name.
-keep class dev.boy.finboy.app.PlaybackSyncWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# WorkManager restores periodic updates by worker class name.
-keep class dev.boy.finboy.update.UpdateWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
