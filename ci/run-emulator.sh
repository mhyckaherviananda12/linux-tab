#!/bin/bash
# Menyalakan emulator tablet Android lalu menjalankan uji. Semua log disimpan.
mkdir -p test-out
LOG=test-out/emulator-setup.log
SDK=${ANDROID_HOME:-$ANDROID_SDK_ROOT}
export PATH=$SDK/cmdline-tools/latest/bin:$SDK/platform-tools:$SDK/emulator:$PATH
IMG="system-images;android-33;google_apis;x86_64"
export ANDROID_USER_HOME=$HOME/.android
export ANDROID_AVD_HOME=$HOME/.android/avd
mkdir -p "$ANDROID_AVD_HOME"
{
  echo "SDK=$SDK"
  ls -la /dev/kvm
  yes | sdkmanager --licenses > /dev/null 2>&1
  sdkmanager --install "platform-tools" "emulator" "$IMG" 2>&1 | tail -5
  avdmanager list device -c | head -40
  DEV=pixel_c
  avdmanager list device -c | grep -qx pixel_c || DEV=medium_tablet
  echo "device=$DEV"
  echo no | avdmanager create avd -n tab -k "$IMG" -d "$DEV" --force 2>&1 | tr '\r' '\n' | tail -5
  ls -la "$ANDROID_AVD_HOME" "$ANDROID_AVD_HOME/tab.avd" 2>&1 | head
  printf 'hw.keyboard=yes\nhw.lcd.density=240\ndisk.dataPartition.size=2048M\nhw.ramSize=3072\n' >> "$ANDROID_AVD_HOME/tab.avd/config.ini"
  df -h "$HOME" | tail -1
  emulator -list-avds
  emulator -version | head -2
} >> "$LOG" 2>&1

emulator -avd tab -no-window -gpu swiftshader_indirect -no-snapshot -noaudio -no-boot-anim -camera-back none -camera-front none > test-out/emulator.log 2>&1 &
EMU_PID=$!

{
  adb start-server
  timeout 300 adb wait-for-device
  BOOT=0
  for i in $(seq 1 120); do
    b=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
    if [ "$b" = "1" ]; then BOOT=1; echo "booted after $((i * 5)) s"; break; fi
    sleep 5
  done
  echo "BOOT=$BOOT"
  adb shell settings put global window_animation_scale 0
  adb shell settings put global transition_animation_scale 0
  adb shell settings put global animator_duration_scale 0
  adb shell input keyevent 82
  adb shell settings put global anr_show_background 0
  sleep 45
  adb shell input keyevent 82
} >> "$LOG" 2>&1

bash ci/emulator-test.sh > test-out/run.log 2>&1
kill $EMU_PID 2>/dev/null
exit 0
