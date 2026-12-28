# Releasing

What a release is made of and who does what. The rules are in the scripts in `tools/release`; this page says how they fit
together. The publishing controller and its policy live elsewhere.

## Before the tag

A tag can be used once, so everything that can go wrong should do so before it exists.

1. The newest section of `CHANGELOG.md` and `mod_version` in `gradle.properties` name the version.
2. CI on that exact main commit is green. Its first job runs `tools/release/runner-ready.sh` on the release machine: are all
   programs there that a release uses, does `gh` work with the token of the job, and does the machine hold no GitHub
   login of its own? It also builds the release twice and prints it as a rehearsal of the handover below.
3. `python3 tools/release/release.py check VERSION COMMIT` says yes. It needs `gh` with a token that may read Actions, the
   full history of main, and `GITHUB_REPOSITORY=brooswit-minecraft/dynamic-foliage-private`.
4. The controller's policy approves the current git blobs of both release workflows.

Then the owner pushes the lightweight tag. `private-release-tag.yml` checks it and starts `private-release-build.yml`.

## The handover

The release build stores nothing as an artifact, so a full artifact storage can't stop it. Its last step prints the jar and
the receipt into the log of the job, one record a line:

```
FOLIAGE-HANDOFF release 0/1300 {"schema": 3, "source_sha": "…", …}
FOLIAGE-HANDOFF release 1/1300 UEsDBBQACAgIAAAAIQAAAAAA…
```

Record 0 is the receipt: commit, tag, file name, size, checksum of both builds, git blob of the workflow, run, attempt and
the tag check's run. The others are the jar in base64, 100 characters each. CI prints the same with the word `rehearsal`
and tag check 0, which is never read as a release.

The controller takes it with

```
receive.py POLICY FOLDER SOURCE_SHA TAG RUN_ID RUN_ATTEMPT PREFLIGHT_RUN
```

from **its own approved copy** of `tools/release`, never from the commit that it publishes. It needs a token that may read
Contents and Actions of the private repository, and writes nothing to GitHub. POLICY is the controller's own file with what
was approved: the git blobs of both release workflows, and id, name and group of the one machine that builds releases.

```
{"workflow_blob": "…", "preflight_blob": "…", "runner_id": 21, "runner_name": "vmi3876597-dynamic-foliage", "runner_group_id": 1}
```

It gives nothing out unless

- the commit holds exactly the two approved workflow files,
- the tag check is that run, in its first attempt, for that tag and commit, pushed by the owner, and green,
- the run is that run and attempt of the release build, on main at that commit, started by the tag check, green, and still so
  after the log was read,
- its only job ran on exactly the approved machine, with every expected step there once and green,
- the log holds every record once, in order, with nothing in between, and the only possible base64 text of its bytes,
- the receipt is, letter for letter, the one that this jar in this run has to have, with both builds the same,
- the jar holds only files on the list in `release.py`, under this version. How many files it has, how big they get and how
  long the mod description is gets measured before anything is unpacked,
- the tag is not one whose build failed. `v0.1.0` stays refused by name.

The folder then holds the jar, its `.sha256` and `build.json`, as the artifact did, and `provenance.json`. `build.json` now has
schema 3, with `size`, `rebuild_sha256` and `workflow_blob` new. Everything else that the controller checks stays its own
work: tag, newest main and its CI, tags that failed before, what is published already.

Every log of GitHub's has colours in it, and newer versions of `gh` refuse to print them. So the log is asked for with
`--allow-escape-sequences` where `gh` knows it. It is read as bytes, up to 32 MB, and never shown. Nothing is taken out of
it: a colour outside of the records means nothing, one in or at a record makes the whole log refused.

### For the controller

`adapter.py ROUTE POLICY SOURCE_SHA TAG RUN_ID RUN_ATTEMPT PREFLIGHT_RUN` is a dry run: it receives, and prints what the
controller would get as JSON. It writes nothing and publishes nothing. In Python that is `order(received, route)`, with the
bytes in `received.files`. ROUTE is the controller's entry for this source and has to be the one in the script: this private
repository to `brooswit-minecraft/dynamic-foliage`, both with their ids.

There is no artifact, so the order has no artifact id or digest. `provenance` says `"transport": "job-log"` instead, with the id
of the job, and size and SHA-256 of the log that the jar was read from. A controller that wants an artifact id has to learn
that other way; it must not be given a made-up one.

What the log can't prove is that the machine itself was honest. That is as it was with the artifact. A second build of the
same commit on another machine gives the same file and can settle it.

## When a build fails

Never move, delete or reuse a tag, and publish nothing by hand. The next version takes its place.

A person can't rerun the release build alone: the job only runs when the tag check started it, and a rerun counts as
started by that person, so it is skipped. GitHub does have one way that keeps all of that: the owner reruns **all jobs** of the
tag check's own run, while main still is at the tagged commit. The tag stays untouched, the check runs again, and starts a new
release build as `github-actions[bot]` beside the failed one, which stays as evidence. But the controller counts a tag with a
failed build as finished, and that is meant to be so. Whether it may ever take a second build is a decision about its policy,
not something to do here. `receive.py` takes only the first attempt of a tag check, so it refuses such a build as well.

For v0.1.0 (build 52355709444 stopped before compiling, because `gh` was not installed) this has not been done, and it is no
longer possible once main has moved on. 0.1.1 is the same mod.
