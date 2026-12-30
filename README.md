# School Management

Needs JDK 26 (as set in pom.xml), Maven and MySQL on localhost:3306.

1. Set your MySQL root password: `export DB_PASSWORD=yourpassword`
   (PowerShell: `$env:DB_PASSWORD="yourpassword"`)
2. Run: `mvn spring-boot:run`
3. Open http://localhost:8080

First-run accounts: admin / Admin@123 and teacher / Teacher@123. Change both passwords after signing in.
