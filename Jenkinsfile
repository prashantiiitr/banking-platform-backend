pipeline {
  agent { label 'banking-build' }
  options { timestamps(); timeout(time: 30, unit: 'MINUTES'); disableConcurrentBuilds(); buildDiscarder(logRotator(numToKeepStr: '10')) }
  stages {
    stage('Checkout') { steps { checkout scm } }
    stage('Verify') { steps { sh './mvnw -B -ntp verify' } }
    stage('Compose validation') { steps { sh 'docker compose config --quiet' } }
    stage('Build images') { steps { sh 'docker compose build' } }
  }
  post { always { junit allowEmptyResults: true, testResults: '**/target/surefire-reports/*.xml'; archiveArtifacts allowEmptyArchive: true, artifacts: '**/target/*.jar' } }
}
