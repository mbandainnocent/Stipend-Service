# Deployment files

Production runs on DigitalOcean App Platform, next to the attendance service. Setup, every setting,
Jenkins and troubleshooting are described once, in `DIGITALOCEAN-DEPLOY-GUIDE.md` of the
`shecancode-attendance-system` repository. When both services change, follow the deploy order
given there.

- `deploy-do.sh` is run by Jenkins after every check has passed. It pushes the tested image to the
  Container Registry, points the App Platform app at it and checks it is healthy. It is the same
  file as in the attendance repository; keep them identical.
- `deploy-remote.sh` and `docker-compose.prod.yml` are for the earlier single-server (EC2) setup.
  Jenkins no longer uses them.

`e2e/run.sh` tests how the stipend is distributed, with both real images, Kafka and PostgreSQL:
cohorts with and without groups, every attendance status, late joiners, corrections, approval and
payment. To run it by hand, build both images and pass their names:

```sh
ATTENDANCE_IMAGE=<attendance image> STIPEND_IMAGE=<stipend image> e2e/run.sh
```
