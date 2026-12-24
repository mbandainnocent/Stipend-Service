# Deploying to the DigitalOcean Droplet with Jenkins

Stipend runs on the same DigitalOcean Droplet as attendance and uses its Kafka and Docker network. Server
setup, `.env` files, Jenkins jobs and exit codes are described once, in `DEPLOYMENT.md` of the
`shecancode-attendance-system` repository. On an empty server deploy attendance first; for an update follow the order given there.

`e2e/run.sh` tests how the stipend is distributed, with both real images, Kafka and PostgreSQL:
cohorts with and without groups, every attendance status, late joiners, corrections, approval and
payment. To run it by hand, build both images and pass their names:

```sh
ATTENDANCE_IMAGE=<attendance image> STIPEND_IMAGE=<stipend image> e2e/run.sh
```
