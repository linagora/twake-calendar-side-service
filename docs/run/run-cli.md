# Compile and run with CLI

Requires maven 3.9.6 + and JDK 21

First compile [Twake mail backend](https://github.com/linagora/tmail-backend) as this project depends on some of its snapshots.

The `tmail-backend` submodule pins the version the CI builds against. It is not needed if the snapshots in your
`~/.m2` are compatible. Initialize it only when the compilation fails on a tmail incompatibility:

```bash
git submodule update --init --depth 1 tmail-backend
cd tmail-backend
git submodule update --init --depth 1 james-project
mvn clean install -Dmaven.javadoc.skip=true -DskipTests -T1C
cd ..
```

The `Update tmail-backend submodule` GitHub action opens a pull request when tmail moves. If tmail broke an API used
here, push the adaptation to another branch, along with the submodule update: the action overwrites its own branch.

In order to compile the application, run:

```bash
mvn clean install
```

Then run it with:

```bash
java -cp twake-calendar-side-service/app/target/twake-calendar-side-service-app-1.0.0-SNAPSHOT.jar com.linagora.calendar.app.TwakeCalendarMain
```