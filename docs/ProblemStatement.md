# Problem statement

Phones given to children usually have every app the household has installed. Existing controls
tend to fall into two groups:

* **Account-based controls** (store ratings, family accounts) that a child can often get around by
  signing out, using another account, or installing apps from elsewhere.
* **On-device blockers** that draw an overlay or use an accessibility service. They are easy to
  defeat (safe mode, force-stop, clearing data, revoking the permission) and can break the phone
  when they go wrong.

A parental control that is meant for real use has to:

1. **Actually enforce** restrictions at the operating-system level, so that "blocked" means the OS
   refuses to launch the app, not that LifeLens tries to hide it.
2. **Be controlled only by the parent**, even though the child holds the phone.
3. **Always be removable by the parent** without a factory reset, and never leave the phone in a
   state where apps stay blocked after LifeLens is gone.
4. **Respect the child's privacy.** Anything involving the camera and faces means processing
   children's biometric data, which is highly sensitive and regulated.

LifeLens addresses (1) with Android **Device Owner** package suspension
([ADR-0002](adr/0002-enforcement-via-package-suspension.md)), (2) and (3) with a parent PIN,
recovery code and verified recovery ([Threat model](ThreatModel.md),
[Recovery runbook](RecoveryRunbook.md)), and (4) by doing all analysis on the device and storing
no images or face data ([ADR-0004](adr/0004-privacy-and-on-device-inference.md),
[Privacy](Privacy.md)).

The longer-term goal is **age-aware** access: an on-device estimate of the user's broad age group
decides which apps are available, with the parent PIN as the fallback whenever the estimate is
uncertain. That part is planned (Milestones 4 and 5) and **not built yet**. Age estimation is
probabilistic; it is not legal age verification and is not presented as such.
