#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Build DSH Phone Bridge for Android 8.1 (API 27) without Gradle."""
import os, sys, subprocess, zipfile, shutil, hashlib

ROOT = os.path.dirname(os.path.abspath(__file__))
JDK = r"D:\AndroidBuild\jdk\jdk-17.0.21.1+2"
SDK = r"D:\AndroidBuild\sdk"
BT = os.path.join(SDK, "build-tools", "30.0.3")
JAR = os.path.join(SDK, "platforms", "android-27", "android.jar")
BUILD = os.path.join(ROOT, "build")
STOREPASS = "dshbridge27release"

def run(cmd, **kw):
    print("+", " ".join(cmd), flush=True)
    env = os.environ.copy()
    env["PATH"] = os.path.join(JDK, "bin") + os.pathsep + BT + os.pathsep + env.get("PATH", "")
    env["JAVA_HOME"] = JDK
    r = subprocess.run(cmd, env=env, cwd=ROOT, **kw)
    if r.returncode != 0:
        raise SystemExit("FAILED: %s (exit %d)" % (cmd[0], r.returncode))
    return r

def main():
    os.makedirs(BUILD, exist_ok=True)
    for d in ("gen", "classes", "dex"):
        p = os.path.join(BUILD, d)
        if os.path.isdir(p): shutil.rmtree(p)
        os.makedirs(p, exist_ok=True)

    reszip = os.path.join(BUILD, "res.zip")
    if os.path.exists(reszip): os.remove(reszip)
    run([os.path.join(BT, "aapt2.exe"), "compile", "--dir", os.path.join(ROOT, "res"), "-o", reszip])

    base = os.path.join(BUILD, "base.apk")
    run([os.path.join(BT, "aapt2.exe"), "link", "-o", base,
         "-I", JAR, "--manifest", os.path.join(ROOT, "AndroidManifest.xml"),
         "-R", reszip, "--java", os.path.join(BUILD, "gen"),
         "--auto-add-overlay", "--min-sdk-version", "27", "--target-sdk-version", "27"])

    rjava = os.path.join(BUILD, "gen", "com", "dsh", "phonebridge27", "R.java")
    srcs = [rjava] + [os.path.join(ROOT, "src", "com", "dsh", "phonebridge27", f)
                      for f in sorted(os.listdir(os.path.join(ROOT, "src", "com", "dsh", "phonebridge27")))
                      if f.endswith(".java")]
    run([os.path.join(JDK, "bin", "javac.exe"), "-source", "8", "-target", "8",
         "-encoding", "UTF-8", "-Xlint:none", "-bootclasspath", JAR,
         "-cp", JAR, "-d", os.path.join(BUILD, "classes")] + srcs)

    classes = [os.path.join(BUILD, "classes", "com", "dsh", "phonebridge27", f)
               for f in sorted(os.listdir(os.path.join(BUILD, "classes", "com", "dsh", "phonebridge27")))
               if f.endswith(".class")]
    run([os.path.join(JDK, "bin", "java.exe"), "-cp", os.path.join(BT, "lib", "d8.jar"), "com.android.tools.r8.D8", "--lib", JAR, "--min-api", "27",
         "--output", os.path.join(BUILD, "dex")] + classes)

    dex = os.path.join(BUILD, "dex", "classes.dex")
    unsigned = os.path.join(BUILD, "unsigned.apk")
    shutil.copyfile(base, unsigned)
    with zipfile.ZipFile(unsigned, "a", zipfile.ZIP_DEFLATED) as z:
        z.write(dex, "classes.dex")

    aligned = os.path.join(BUILD, "aligned.apk")
    run([os.path.join(BT, "zipalign.exe"), "-f", "-p", "4", unsigned, aligned])

    ks = os.path.join(BUILD, "release.jks")
    if not os.path.exists(ks):
        run([os.path.join(JDK, "bin", "keytool.exe"), "-genkeypair", "-keystore", ks,
             "-alias", "dshbridge", "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
             "-storepass", STOREPASS, "-keypass", STOREPASS,
             "-dname", "CN=DSH Phone Bridge, OU=Xi, O=Home, L=Home, ST=Home, C=CN"])

    out = os.path.join(ROOT, "dsh-phone-bridge-android8-v1.0.8.apk")
    run([os.path.join(JDK, "bin", "java.exe"), "-cp", os.path.join(BT, "lib", "apksigner.jar"), "com.android.apksigner.ApkSignerTool", "sign", "--ks", ks, "--ks-key-alias", "dshbridge",
         "--ks-pass", "pass:" + STOREPASS, "--key-pass", "pass:" + STOREPASS,
         "--out", out, aligned])
    run([os.path.join(JDK, "bin", "java.exe"), "-cp", os.path.join(BT, "lib", "apksigner.jar"), "com.android.apksigner.ApkSignerTool", "verify", "--verbose", "--print-certs", out])
    print("APK:", out, os.path.getsize(out), "bytes")
    print("SHA256:", hashlib.sha256(open(out, "rb").read()).hexdigest())
    run([os.path.join(BT, "aapt2.exe"), "dump", "badging", out])

if __name__ == "__main__":
    main()
