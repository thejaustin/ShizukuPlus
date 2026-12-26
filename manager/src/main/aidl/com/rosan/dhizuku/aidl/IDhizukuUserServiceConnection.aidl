// Wire interface of Dhizuku-API (MIT, Copyright iamr0s), https://github.com/iamr0s/Dhizuku-API
// Method order fixes the transaction codes; keep it.
package com.rosan.dhizuku.aidl;

import android.os.Bundle;
import android.os.IBinder;

interface IDhizukuUserServiceConnection {
    oneway void connected(in Bundle bundle, IBinder service);
    oneway void died(in Bundle bundle);
    oneway void failed(in Bundle bundle, int reason);
}
