// Tests, builds and deploys SheCanCODE Stipend to DigitalOcean App Platform. Every check is a
// script in this repository that can also be run by hand. Setup: section 11 of DIGITALOCEAN-DEPLOY-GUIDE.md (attendance repository).

// Where a green build goes. Empty appId = that environment is switched off.
//   branch      a push to this branch deploys automatically; null = manual only
//   appId       the App Platform app (doctl apps list, or the ID in the app's URL)
//   component   the service's name inside that app
//   registry    the DigitalOcean Container Registry; repository = the image's name in it
ENVIRONMENTS = [
  production: [
    branch         : 'main',
    appId          : '',
    component      : 'stipend',
    registry       : 'shecancode',
    repository     : 'shecancode-stipend',
    tokenCredential: 'do-api-token',
    publicUrl      : '', // e.g. https://stipend-api.igirerwanda.org/actuator/health
  ],
]

pipeline {
  agent any
  parameters {
    choice(name: 'DEPLOY_ENV', choices: ['auto', 'none'] + ENVIRONMENTS.keySet().toList(),
           description: 'auto = by branch, none = test only, or pick an environment')
  }
  options {
    timestamps()
    timeout(time: 45, unit: 'MINUTES')
    disableConcurrentBuilds()
    buildDiscarder(logRotator(numToKeepStr: '30'))
  }
  environment {
    JAVA_HOME = '/usr/lib/jvm/temurin-21-jdk'
    IMAGE = "shecancode-stipend:${env.BUILD_TAG.replaceAll('[^A-Za-z0-9_.-]', '-')}"
  }
  stages {
    stage('Malware scan') {
      // Before Maven: a planted build plugin must be found before it can run.
      steps { sh 'ci/scan-malware.sh' }
    }
    stage('Test') {
      steps { sh 'ci/test.sh' }
      post { always { junit 'target/surefire-reports/TEST-*.xml' } }
    }
    stage('Build image') {
      steps { sh 'docker build -t "$IMAGE" .' }
    }
    stage('Stipend end-to-end') {
      // Uses the attendance image from the last green main build of the attendance job.
      steps { sh 'STIPEND_IMAGE="$IMAGE" e2e/run.sh' }
      post { always { archiveArtifacts artifacts: 'e2e/e2e.log', allowEmptyArchive: true } }
    }
    stage('Deploy') {
      when { expression { deployTarget() != null } }
      steps {
        script {
          def name = deployTarget()
          def t = ENVIRONMENTS[name]
          withCredentials([string(credentialsId: t.tokenCredential, variable: 'DIGITALOCEAN_ACCESS_TOKEN')]) {
            int rc = sh(returnStatus: true, script: """
              deploy/deploy-do.sh '${t.appId}' '${t.component}' '${t.registry}' '${t.repository}' "\$IMAGE" '${env.GIT_COMMIT}' '${t.publicUrl}'
            """)
            def result = [0: 'deployed', 3: 'the new version failed, the previous one is still live',
                          4: 'DEPLOYED BUT NOT HEALTHY, needs attention now'][rc] ?: 'stopped before changing anything'
            currentBuild.description = "${name}: ${result}"
            if (rc != 0) { error("Deploy to ${name}: ${result} (exit ${rc})") }
          }
        }
      }
    }
  }
  post {
    failure {
      script {
        if (env.NOTIFY_EMAIL) {
          mail(to: env.NOTIFY_EMAIL, subject: "[SheCanCODE Stipend] build ${env.BUILD_NUMBER} failed",
               body: "${currentBuild.description ?: 'A check failed. Nothing was deployed.'}\n${env.BUILD_URL}")
        }
      }
    }
    cleanup {
      sh 'docker rmi "$IMAGE" > /dev/null 2>&1 || true'
      deleteDir()
    }
  }
}

/** The environment this build deploys to, or null. */
def deployTarget() {
  def choice = params.DEPLOY_ENV ?: 'auto'
  if (choice == 'none' || env.CHANGE_ID) { return null }
  def name = choice == 'auto' ? null : choice
  if (choice == 'auto') {
    for (String e : ENVIRONMENTS.keySet()) {
      if (ENVIRONMENTS[e].branch && ENVIRONMENTS[e].branch == env.BRANCH_NAME) { name = e }
    }
  }
  if (name && !ENVIRONMENTS[name].appId) {
    if (choice != 'auto') { error("Environment '${name}' has no appId yet. Set it in the Jenkinsfile.") }
    echo "Not deploying: '${name}' has no appId yet."
    return null
  }
  return name
}
