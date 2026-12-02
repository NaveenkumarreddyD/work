// Build the Payments contract on a trusted branch.
pipeline {
    agent any
    options {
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
        stage('Build and validate Payments') {
            steps {
                sh '''
                    set -eu
                    mkdir -p build/payments
                    .tools/deck file openapi2kong --select-tag owner-payments -s apis/billing/payments/openapi.yaml -o build/payments/generated.yaml
                    .tools/deck file patch environments/nonprod/dev/apis/billing/payments.yaml -s build/payments/generated.yaml -o build/payments/kong.yaml
                    .tools/deck file validate build/payments/kong.yaml
                '''
                archiveArtifacts artifacts: 'build/payments/kong.yaml', fingerprint: true
            }
        }
        stage('Preview Payments changes in spire-dev') {
            steps {
                withCredentials([string(credentialsId: 'konnect-cicd-dev-token', variable: 'DECK_KONNECT_TOKEN')]) {
                    sh '''
                        set +x
                        .tools/deck gateway diff build/payments/kong.yaml --konnect-addr https://us.api.konghq.com --konnect-control-plane-name spire-dev --select-tag owner-payments
                    '''
                }
            }
        }
    }
}
