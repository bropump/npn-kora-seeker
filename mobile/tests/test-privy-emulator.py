#!/usr/bin/env python3
"""Exercise the Android Privy signer on a disposable emulator over verified loopback TLS."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

repo = Path(__file__).resolve().parents[2]
adb = str(Path(os.environ["ANDROID_HOME"]) / "platform-tools/adb")
serial = sys.argv[1] if len(sys.argv) == 2 else ""
if not serial.startswith("emulator-") or subprocess.check_output(
    [adb, "-s", serial, "shell", "getprop", "ro.kernel.qemu"], text=True
).strip() != "1":
    sys.exit("Pass the serial of a running Android emulator.")


def run(*args, cwd=repo):
    subprocess.run(args, cwd=cwd, check=True)


def replace(path, original, replacement):
    text = path.read_text()
    if text.count(original) != 1:
        raise RuntimeError(f"Fixture construction no longer matches {path.name}")
    path.write_text(text.replace(original, replacement))


with tempfile.TemporaryDirectory(prefix="npn-privy-test-") as temp:
    root = Path(temp)
    mobile = root / "mobile"
    native = mobile / "native"
    native.mkdir(parents=True)
    run(repo / "scripts/build-apk.sh", "--prepare-kora")
    for item in ["kora", "scripts", "jars", "android-kora.patch"]:
        (root / item).symlink_to(repo / item)
    for item in ["java", "kotlin", "assets", "redis", "build.gradle", "settings.gradle",
                 "gradle.properties", "AndroidManifest.xml", "build-native.sh"]:
        (mobile / item).symlink_to(repo / "mobile" / item)
    shutil.copytree(repo / "mobile/res", mobile / "res")
    shutil.copytree(repo / "mobile/native/src", native / "src")
    for item in ["Cargo.toml", "Cargo.lock"]:
        shutil.copyfile(repo / "mobile/native" / item, native / item)
    tests = mobile / "src/androidTest"
    (tests / "assets").mkdir(parents=True)
    (tests / "java").symlink_to(repo / "mobile/src/androidTest/java")

    # The unmodified production SDK requires HTTPS and refuses every redirect. Trust
    # one ephemeral CA in this copy only. Neither endpoint nor CA enters a release APK.
    metadata = json.loads(subprocess.check_output(
        ["cargo", "+stable", "metadata", "--locked", "--format-version", "1",
         "--filter-platform", "aarch64-linux-android"], cwd=native))
    package = next(p for p in metadata["packages"] if p["name"] == "solana-keychain")
    sdk = root / "solana-keychain"
    shutil.copytree(Path(package["manifest_path"]).parent, sdk)
    (native / "Cargo.toml").open("a").write('\n[patch.crates-io]\nsolana-keychain = { path = "../../solana-keychain" }\n')
    replace(native / "src/privy.rs",
            "PrivySigner::new(c.app_id.clone(), c.app_secret.clone(), c.wallet_id.clone())",
            """PrivySigner::from_config(solana_keychain::privy::PrivySignerConfig {
                app_id: c.app_id.clone(), app_secret: c.app_secret.clone(), wallet_id: c.wallet_id.clone(),
                api_base_url: Some("https://127.0.0.1:28993".into()), http_client_config: None,
                authorization_context: None,
                authorization_request_expiry: solana_keychain::privy::PrivyAuthorizationRequestExpiry::Default,
            })""")
    replace(sdk / "src/http_client_config.rs", ".https_only(true)",
            '.add_root_certificate(reqwest::Certificate::from_pem(include_bytes!("qa-ca.pem")).unwrap()).https_only(true)')

    def keytool(*args):
        run(Path(os.environ["JAVA_HOME"]) / "bin/keytool", *args, "-storepass", "disposable-fixture", cwd=root)

    for alias in ["ca", "localhost"]:
        opts = ["-ext", "bc=ca:true"] if alias == "ca" else []
        keytool("-genkeypair", "-alias", alias, "-dname", f"CN={alias}", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "10", "-storetype", "PKCS12", "-keystore", f"{alias}.p12", *opts)
    keytool("-certreq", "-alias", "localhost", "-keystore", "localhost.p12", "-file", "request.pem")
    keytool("-gencert", "-alias", "ca", "-keystore", "ca.p12", "-infile", "request.pem", "-outfile", "server.pem",
            "-rfc", "-validity", "8", "-ext", "SAN=ip:127.0.0.1,dns:localhost", "-ext", "EKU=serverAuth")
    keytool("-exportcert", "-rfc", "-alias", "ca", "-keystore", "ca.p12", "-file", "ca.pem")
    for alias, cert in [("ca", "ca.pem"), ("localhost", "server.pem")]:
        keytool("-importcert", "-noprompt", "-alias", alias, "-keystore", "localhost.p12", "-file", cert)
    shutil.copyfile(root / "ca.pem", sdk / "src/qa-ca.pem")
    shutil.copyfile(root / "localhost.p12", tests / "assets/loopback-privy.p12")
    # Keep the instrumented build and all native output out of the production project.
    existing = (repo / "mobile/native/target").resolve()
    if sys.platform == "darwin" and existing.is_dir():
        # An APFS clone reuses compiled dependencies while keeping both build trees independent.
        subprocess.run(["cp", "-cR", existing, native / "target"], check=False)
    os.environ["CARGO_TARGET_DIR"] = str(native / "target")
    with open(os.devnull, "w") as quiet:
        subprocess.run(["cargo", "+stable", "metadata", "--format-version", "1", "--filter-platform",
                        "aarch64-linux-android"], cwd=native, stdout=quiet, check=True)
    run("bash", "./build-native.sh", cwd=mobile)
    libs = mobile / "build/native-libs/arm64-v8a"
    libs.mkdir(parents=True)
    shutil.copy2(native / "target/aarch64-linux-android/release/libneiro_seeker.so", libs)
    run(os.environ.get("GRADLE", "gradle"), "assembleDebug", "assembleDebugAndroidTest",
        "-PnpnApplicationId=com.neiropay.seeker.privyqa", cwd=mobile)
    for apk in ["debug/NpnKora-debug.apk", "androidTest/debug/NpnKora-debug-androidTest.apk"]:
        run(adb, "-s", serial, "install", "-r", mobile / "build/outputs/apk" / apk)
    result = subprocess.check_output([adb, "-s", serial, "shell", "am", "instrument", "-w", "-e", "privyFixture",
        "yes", "-e", "class", "com.neiropay.seeker.PrivyWalletTest",
        "com.neiropay.seeker.privyqa.uicheck.test/androidx.test.runner.AndroidJUnitRunner"], text=True)
    print(result)
    if "OK (1 test)" not in result:
        sys.exit(1)
