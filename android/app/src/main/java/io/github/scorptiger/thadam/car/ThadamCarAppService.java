package io.github.scorptiger.thadam.car;

import android.content.pm.ApplicationInfo;
import androidx.annotation.NonNull;
import androidx.car.app.CarAppService;
import androidx.car.app.Session;
import androidx.car.app.validation.HostValidator;

/** Android Auto entry point. */
public class ThadamCarAppService extends CarAppService {
    @NonNull @Override
    public HostValidator createHostValidator() {
        // Test builds connect to any host (for the desktop head unit). Google Play builds only to the
        // genuine Android Auto hosts listed by the Car App Library.
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR;
        return new HostValidator.Builder(getApplicationContext())
            .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
            .build();
    }
    @NonNull @Override
    public Session onCreateSession() { return new ThadamSession(); }
}
