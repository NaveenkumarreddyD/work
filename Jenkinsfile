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
                    .tools/deck file openapi2kong -s apis/billing/payments/openapi.yaml -o build/payments/kong.yaml
                    .tools/deck file validate build/payments/kong.yaml
                '''
                sh 'python3 governance/check_routes.py apis/billing/payments/openapi.yaml build/payments/kong.yaml'
                archiveArtifacts artifacts: 'build/payments/kong.yaml', fingerprint: true
            }
        }
    }
}
