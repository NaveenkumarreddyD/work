// MR validation only. No deployment credentials, privileged sockets or deploy network.
pipeline {
  agent any
  options { skipDefaultCheckout(); timestamps(); timeout(time: 20, unit: 'MINUTES'); disableConcurrentBuilds() }
  stages {
    stage('Check Out Source') { steps { checkout scm } }
    stage('Scan for Secrets') { steps { sh 'bash scripts/check.sh scan' } }
    stage('Validate API Contracts') { steps { sh 'bash scripts/check.sh validate' } }
  }
  post { always { archiveArtifacts artifacts: 'evidence/security/*.json', allowEmptyArchive: true } }
}
