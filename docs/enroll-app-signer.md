# Use one signing key for your own Shizuku clients

A trusted signer rule covers every app signed by that key in the Android profile where you add the rule, including apps installed later. Those apps can request the privileges of the running Shizuku server. Use a dedicated release key for apps you intend to trust together. Anyone who obtains the private key can sign another app that qualifies. Never enroll a shared debug certificate or a publicly distributed test key.

## Prepare the certificate

If you have an installed app signed with the intended key, select that app in ShizukuPlus to read its signing certificate. Compare the displayed SHA-256 fingerprint with your signing records.

To create a dedicated key on a development computer with a JDK, run the following command and answer the password prompts. Keep an encrypted backup of the keystore and password.

```sh
keytool -genkeypair -keystore shizuku-clients.p12 -storetype PKCS12 \
  -alias shizuku-clients -keyalg RSA -keysize 3072 -validity 10000
```

Sign the client APKs with that key using the normal Android release-signing process. Export the public certificate for enrollment on each device.

```sh
keytool -exportcert -rfc -keystore shizuku-clients.p12 \
  -alias shizuku-clients -file shizuku-clients.pem
keytool -printcert -file shizuku-clients.pem
```

Transfer only the PEM certificate to the device. The private key and keystore password stay on the signing computer. If a distribution service re-signs your APK, enroll the certificate on the APK delivered to the device. A service's upload certificate can differ from its app-signing certificate.

## Manage access

Open **Settings → Trusted signing certificates** in ShizukuPlus, select the installed app or import the public certificate, check the SHA-256 fingerprint, and confirm the grant. Repeat enrollment on each Android profile that should trust the signer. Remove the certificate when retiring the key or if it is compromised. Review any permissions you separately granted to individual apps.
