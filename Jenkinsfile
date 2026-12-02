// Standalone trusted DEV connection-test job. Pin the SCM branch in Jenkins.
pipeline {
    agent { label 'kong-nonprod' }
    options {
        skipDefaultCheckout()
        disableConcurrentBuilds()
        timeout(time: 10, unit: 'MINUTES')
    }
    stages {
        stage('Download and verify decK') {
            steps {
                dir('.tools') {
                    deleteDir()
                    sh '''
                        set -eu
                        curl -fsSL --retry 3 -o deck.tar.gz \
                          https://github.com/Kong/deck/releases/download/v1.70.0/deck_1.70.0_linux_amd64.tar.gz
                        echo '699efa3af4d00f7ab697a5cbb6d08cf349bf0f3840f9f087a4bf93679988ebf0  deck.tar.gz' | sha256sum -c -
                        tar -xzf deck.tar.gz
                        ./deck version
                    '''
                }
            }
        }
        stage('Test connection to spire-dev') {
            steps {
                withCredentials([string(credentialsId: 'konnect-cicd-dev-token', variable: 'DECK_KONNECT_TOKEN')]) {
                    sh '''
                        set +x
                        .tools/deck gateway ping \
                          --konnect-addr https://us.api.konghq.com \
                          --konnect-control-plane-name spire-dev
                    '''
                }
            }
        }
    }
}
