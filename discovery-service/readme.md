#Start building of all modules from root of the repo
---
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
mvn -version

mvn clean compile

mvn spring-boot:run
