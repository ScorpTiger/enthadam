package io.github.scorptiger.thadam;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(ThadamNativePlugin.class);
        super.onCreate(savedInstanceState);
    }
}
