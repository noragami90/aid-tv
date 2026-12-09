package com.noragami.aidtv

import android.app.admin.DeviceAdminReceiver

/** Право «блокировка экрана»: им Аид ТВ выключает телевизор по команде Аида. Включается один раз:
 *  adb shell dpm set-active-admin com.noragami.aidtv/.SleepAdmin */
class SleepAdmin : DeviceAdminReceiver()
